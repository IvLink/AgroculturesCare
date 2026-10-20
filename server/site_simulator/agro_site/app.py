import asyncio
import os
import logging
from contextlib import asynccontextmanager, suppress
from datetime import datetime, timedelta, timezone
from pathlib import Path
from threading import Lock

from fastapi import FastAPI, HTTPException, Query

from .models import Device, EventRecord, Reading, Scenario, ScenarioRequest, Snapshot, Zone
from .event_rules import TEST_RULES
from .simulator import simulate
from .store import TelemetryStore
from .push_store import PushStore
from .push_delivery import FcmSender, PushDelivery
from .push_routes import push_router
from .access_store import SiteAccessStore
from .access_routes import access_router, install_access_guard
from .device_source import DeviceSource
from .device_policy import load_policy
from .restore_guard import store_restore_pending
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse


def create_app(database: Path | None = None, interval: float = 5.0, clock=None, push_sender=None,
               allow_simulator_control=False, source=None, pico_database=None, board_id=None,
               allow_fixture_source=False, device_policy_file=None) -> FastAPI:
    if interval <= 0:
        raise ValueError("Sampling interval must be positive")
    clock = clock or (lambda: datetime.now(timezone.utc))
    source=source or os.environ.get("SITE_DATA_SOURCE","simulator")
    if source not in ("simulator","device","fixture"):
        raise ValueError("Unknown SITE_DATA_SOURCE")
    if source=="fixture" and not (allow_fixture_source or os.environ.get("SITE_ALLOW_FIXTURE")=="1"):
        raise ValueError("Fixture source must be explicitly enabled")
    pico_database=pico_database or os.environ.get("SITE_PICO_DB")
    board_id=board_id or os.environ.get("SITE_PICO_BOARD_ID")
    policy_file=device_policy_file or os.environ.get("SITE_DEVICE_POLICY")
    if source == "simulator" and policy_file:
        raise ValueError("DEVICE policy cannot configure the simulator")
    policy=load_policy(policy_file,board_id)
    configured_database=os.environ.get("SITE_API_DB") or os.environ.get("SITE_SIMULATOR_DB")
    if source!="simulator" and (not pico_database or not board_id or database is None and not configured_database):
        raise ValueError("Device/fixture requires an explicit API DB, acquisition DB and board ID")
    database = database or Path(configured_database or Path(__file__).parents[1] / "data" / "telemetry.sqlite3")
    mutation = Lock()

    def sample(store: TelemetryStore):
        with mutation:
            if device_source is not None:
                device_source.sync(store,clock())
                return
            scenario = store.scenario()
            if scenario not in (Scenario.CONNECTION_ERROR, Scenario.MISSING_DATA):
                now = clock()
                store.write(simulate(scenario, now), now)
            else:
                store.tick(clock(), force_unknown=True)

    @asynccontextmanager
    async def lifespan(application: FastAPI):
        nonlocal device_source
        device_source=DeviceSource(pico_database,board_id,source) if source!="simulator" else None
        store = TelemetryStore(database,source,board_id,device_source.archive.archive_id if device_source else None,policy=policy)
        application.state.store = store
        application.state.access_store = SiteAccessStore(store)
        application.state.access_store.disable_unenrolled_push()
        push_allowed=(source=="simulator" or source=="device" and policy is not None and policy.push_enabled) and not store_restore_pending(store)
        sender = push_sender if push_allowed else None
        if push_allowed and sender is None and os.environ.get("GOOGLE_APPLICATION_CREDENTIALS"):
            try:
                sender = FcmSender()
            except Exception as error:
                logging.getLogger(__name__).warning("Push initialization unavailable (%s)", type(error).__name__)
        application.state.push_sender = sender
        application.state.push_store = PushStore(store)
        sample(store)

        async def worker():
            while True:
                await asyncio.sleep(interval if source=="simulator" else min(interval,1))
                await asyncio.to_thread(sample, store)

        task = asyncio.create_task(worker())
        delivery_stop = asyncio.Event()
        async def delivery_worker():
            if sender is None:
                return
            delivery = PushDelivery(application.state.push_store, sender, clock)
            while not delivery_stop.is_set():
                try:
                    await asyncio.to_thread(delivery.step)
                except Exception as error:
                    logging.getLogger(__name__).warning("Push queue unavailable (%s)", type(error).__name__)
                try:
                    await asyncio.wait_for(delivery_stop.wait(), timeout=2)
                except asyncio.TimeoutError:
                    pass

        delivery_task = asyncio.create_task(delivery_worker())
        try:
            yield
        finally:
            try:
                task.cancel()
                with suppress(asyncio.CancelledError):
                    await task
            finally:
                # to_thread cancellation cannot stop an HTTP send: let it finish before closing its SDK owner.
                delivery_stop.set()
                await delivery_task
                if sender is not None and hasattr(sender, "close"):
                    sender.close()

    application = FastAPI(title="AgroAI site simulator", version="1.0", lifespan=lifespan,
                          docs_url=None, redoc_url=None, openapi_url=None)
    install_access_guard(application, allow_simulator_control and source=="simulator")
    application.include_router(access_router(clock))
    application.include_router(push_router(clock))

    @application.exception_handler(RequestValidationError)
    async def validation_error(request, error):
        # Pydantic's default includes input values; pairing codes must not be echoed into errors.
        return JSONResponse({"detail": [{"loc": item["loc"], "type": item["type"]} for item in error.errors()]}, status_code=422)

    @application.get("/health")
    def health():
        return {"status": "ok", "origin": source, "schema_version": 1}

    @application.get("/api/v1/zones", response_model=list[Zone])
    def zones():
        return [Zone()]

    def snapshot(zone_id: str, hours: int, event_limit: int = 50) -> Snapshot:
        if zone_id != "zone-1":
            raise HTTPException(404, "Unknown zone")
        with mutation:
            now = clock()
            scenario, readings, history = application.state.store.frame(now, hours)
            if source!="simulator":
                scenario=Scenario.NORMAL
            events = application.state.store.events(zone_id, now, event_limit, force_unknown=scenario == Scenario.MISSING_DATA or device_source is not None and device_source.failed) if source=="simulator" or policy else []
            received=application.state.store.device_received() if source!="simulator" else None
            connection=None if source=="simulator" else ("waiting" if received is None else
                "disconnected" if device_source.failed or now-received>timedelta(seconds=15) or received>now else "connected")
            if source!="simulator" and not readings:
                readings=device_source.waiting()
        if scenario == Scenario.CONNECTION_ERROR:
            raise HTTPException(503, "Simulated telemetry service outage")
        # Missing data retains its original timestamps; repeated reads never make it fresh again.
        readings = [reading.model_copy(update={"quality": "stale"})
                    if reading.quality == "current" and reading.measured_at is not None
                    and (scenario == Scenario.MISSING_DATA or connection=="disconnected" or now - reading.measured_at > timedelta(minutes=15)) else reading for reading in readings]
        return Snapshot(scenario=scenario, generated_at=now, readings=readings, history=history, events=events,
                        history_hours=hours, history_bucket_seconds=300 if hours <= 24 else 1800,
                        origin=source,device=Device() if source=="simulator" else Device(id=device_source.device_id,
                        name=("Pico H" if source=="device" else "Тестовые кадры Pico")+" · "+board_id[-6:]),
                        connection=connection,last_received_at=received,timestamp_kind="host_received_utc" if source!="simulator" else None,
                        events_configured=source=="simulator" or policy is not None)

    @application.get("/api/v1/event-rules")
    def event_rules():
        return {"origin":source,"test_rules":source=="simulator","rules":TEST_RULES if source=="simulator" else [rule.rule() for rule in policy.rules] if policy else [],
                "usb":policy.usb if policy else None,"policy_id":policy.fingerprint if policy else None}

    @application.get("/api/v1/zones/{zone_id}/events", response_model=list[EventRecord])
    def event_history(zone_id: str, limit: int = Query(50, ge=1, le=100)):
        return snapshot(zone_id, 24, limit).events

    @application.get("/api/v1/zones/{zone_id}/snapshot", response_model=Snapshot)
    def get_snapshot(zone_id: str, hours: int = Query(24, ge=1, le=168)):
        return snapshot(zone_id, hours)

    @application.get("/api/v1/zones/{zone_id}/current", response_model=list[Reading])
    def current(zone_id: str):
        return snapshot(zone_id, 24).readings

    @application.get("/api/v1/zones/{zone_id}/history", response_model=list[Reading])
    def history(zone_id: str, hours: int = Query(24, ge=1, le=168)):
        return snapshot(zone_id, hours).history

    @application.get("/api/v1/simulator")
    def simulator_state():
        return {"scenario": application.state.store.scenario(), "interval_seconds": interval,
                "zone": Zone(), "device": Device()}

    @application.post("/api/v1/simulator")
    def change_scenario(request: ScenarioRequest):
        with mutation:
            store = application.state.store
            store.set_scenario(request.scenario)
            if request.scenario not in (Scenario.CONNECTION_ERROR, Scenario.MISSING_DATA):
                now = clock()
                store.write(simulate(request.scenario, now), now)
            else:
                store.tick(clock(), force_unknown=True)
        return {"scenario": request.scenario}

    device_source = None
    return application


app = create_app()

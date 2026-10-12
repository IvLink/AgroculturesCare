import asyncio
import os
from contextlib import asynccontextmanager, suppress
from datetime import datetime, timedelta, timezone
from pathlib import Path
from threading import Lock

from fastapi import FastAPI, HTTPException, Query

from .models import Device, EventRecord, Reading, Scenario, ScenarioRequest, Snapshot, Zone
from .event_rules import TEST_RULES
from .simulator import simulate
from .store import TelemetryStore


def create_app(database: Path | None = None, interval: float = 5.0, clock=None) -> FastAPI:
    if interval <= 0:
        raise ValueError("Sampling interval must be positive")
    clock = clock or (lambda: datetime.now(timezone.utc))
    database = database or Path(os.environ.get("SITE_SIMULATOR_DB", Path(__file__).parents[1] / "data" / "telemetry.sqlite3"))
    mutation = Lock()

    def sample(store: TelemetryStore):
        with mutation:
            scenario = store.scenario()
            if scenario not in (Scenario.CONNECTION_ERROR, Scenario.MISSING_DATA):
                now = clock()
                store.write(simulate(scenario, now), now)
            else:
                store.tick(clock(), force_unknown=True)

    @asynccontextmanager
    async def lifespan(application: FastAPI):
        store = TelemetryStore(database)
        application.state.store = store
        sample(store)

        async def worker():
            while True:
                await asyncio.sleep(interval)
                await asyncio.to_thread(sample, store)

        task = asyncio.create_task(worker())
        try:
            yield
        finally:
            task.cancel()
            with suppress(asyncio.CancelledError):
                await task

    application = FastAPI(title="AgroAI site simulator", version="1.0", lifespan=lifespan)

    @application.get("/health")
    def health():
        return {"status": "ok", "origin": "simulator", "schema_version": 1}

    @application.get("/api/v1/zones", response_model=list[Zone])
    def zones():
        return [Zone()]

    def snapshot(zone_id: str, hours: int, event_limit: int = 50) -> Snapshot:
        if zone_id != "zone-1":
            raise HTTPException(404, "Unknown zone")
        with mutation:
            now = clock()
            scenario, readings, history = application.state.store.frame(now, hours)
            events = application.state.store.events(zone_id, now, event_limit, force_unknown=scenario == Scenario.MISSING_DATA)
        if scenario == Scenario.CONNECTION_ERROR:
            raise HTTPException(503, "Simulated telemetry service outage")
        # Missing data retains its original timestamps; repeated reads never make it fresh again.
        readings = [reading.model_copy(update={"quality": "stale"})
                    if reading.quality == "current" and reading.measured_at is not None
                    and (scenario == Scenario.MISSING_DATA or now - reading.measured_at > timedelta(minutes=15)) else reading for reading in readings]
        return Snapshot(scenario=scenario, generated_at=now, readings=readings, history=history, events=events)

    @application.get("/api/v1/event-rules")
    def event_rules():
        return {"origin": "simulator", "test_rules": True, "rules": TEST_RULES}

    @application.get("/api/v1/zones/{zone_id}/events", response_model=list[EventRecord])
    def event_history(zone_id: str, limit: int = Query(50, ge=1, le=100)):
        return snapshot(zone_id, 24, limit).events

    @application.get("/api/v1/zones/{zone_id}/snapshot", response_model=Snapshot)
    def get_snapshot(zone_id: str, hours: int = Query(24, ge=1, le=24)):
        return snapshot(zone_id, hours)

    @application.get("/api/v1/zones/{zone_id}/current", response_model=list[Reading])
    def current(zone_id: str):
        return snapshot(zone_id, 24).readings

    @application.get("/api/v1/zones/{zone_id}/history", response_model=list[Reading])
    def history(zone_id: str, hours: int = Query(24, ge=1, le=24)):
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

    return application


app = create_app()

from datetime import timedelta
import re
from uuid import UUID
import pytest
from fastapi.testclient import TestClient
from auth_support import BASE, IID
from agro_site.access_store import AccessError, SiteAccessStore
from agro_site.app import create_app
from agro_site.models import Reading
from agro_site.push_store import PushError, PushStore
from agro_site.store import TelemetryStore

READS = ["/api/v1/zones", "/api/v1/event-rules", "/api/v1/push/status",
         *[f"/api/v1/zones/zone-1/{name}" for name in ("current", "snapshot", "history", "events")]]


def checked(response, status):
    assert response.status_code == status
    assert response.headers.get("cache-control") == "no-store"
    return response


def headers(binding):
    return {"Authorization": f"Bearer {binding['credential']}"}


@pytest.fixture
def access(tmp_path):
    return SiteAccessStore(TelemetryStore(tmp_path / "access.sqlite3"))


@pytest.fixture
def site(tmp_path, monkeypatch):
    monkeypatch.setattr("agro_site.app.PushDelivery.step", lambda self: False)
    clock = [BASE]
    app = create_app(tmp_path / "http.sqlite3", interval=1_000_000,
                     clock=lambda: clock[0], push_sender=object())
    with TestClient(app, base_url="https://testserver") as client:
        app.state.push_sender = None
        yield app, client, clock


def bootstrap(site):
    app, client, clock = site
    code = app.state.access_store.create_code("zone-1", clock[0])
    return checked(client.post("/api/v1/access/pair",
        json={"code": code, "installation_id": IID}), 200).json()


@pytest.mark.parametrize("path", READS + ["/api/v1/access/pair"])
def test_anonymous_reads_fail_closed(site, path):
    response = checked(site[1].get(path), 401)
    assert response.json() == {"detail": {"code": "site_access_required"}}
    assert response.headers["www-authenticate"] == "Bearer"


@pytest.mark.parametrize("authorization", [
    "", "Basic abc", "Bearer short", "Bearer " + "x" * 39,
    "Bearer " + "x" * 129, "bearer " + "x" * 43, "Bearer " + "x" * 40,
])
def test_invalid_bearers_are_challenged(site, authorization):
    response = checked(site[1].get(READS[0], headers={"Authorization": authorization}), 401)
    assert response.json() == {"detail": {"code": "site_access_required"}}
    assert response.headers["www-authenticate"] == "Bearer"


def test_pair_without_firebase_fid_or_notification_consent_grants_only_zone_reads(site):
    app, client, _ = site
    checked(client.get("/health"), 200)
    checked(client.head("/health"), 401)
    assert checked(client.get("/api/v1/push/status", headers=headers(bootstrap(site))), 200).json() == {"configured": False}
    binding = bootstrap(site)
    assert set(binding) == {"installation_id", "zone_id", "site_id", "credential"}
    assert (binding["installation_id"], binding["zone_id"]) == (IID, "zone-1")
    UUID(binding["site_id"])
    for path in READS:
        checked(client.get(path, headers=headers(binding)), 200)
    for endpoint in ("current", "snapshot", "history", "events"):
        checked(client.get(f"/api/v1/zones/other/{endpoint}", headers=headers(binding)), 403)
    with app.state.store.connect() as db:
        assert db.execute("SELECT credential_hash FROM site_access_devices").fetchall() == [
            (SiteAccessStore.digest(binding["credential"]),)]
        assert db.execute("SELECT installation_id FROM push_devices").fetchall() == []


@pytest.mark.parametrize("authorized", [False, True])
def test_docs_and_remote_simulator_control_remain_closed(site, authorized):
    app, client, _ = site
    auth = headers(bootstrap(site)) if authorized else {}
    before = app.state.store.scenario()
    for path in ("/docs", "/redoc", "/openapi.json", "/api/v1/simulator"):
        checked(client.get(path, headers=auth), 404)
    checked(client.post("/api/v1/simulator", headers=auth, json={"scenario": "hot_and_dry"}), 404)
    assert app.state.store.scenario() == before


@pytest.mark.parametrize("forwarded", [
    {"X-Forwarded-Proto": "https"},
    {"Forwarded": "for=127.0.0.1;proto=https"},
    {"Host": "localhost", "X-Forwarded-Proto": "https"},
])
def test_forwarded_headers_cannot_grant_plaintext_access_or_pairing(site, forwarded):
    app, client, clock = site
    binding = bootstrap(site)
    checked(client.get("http://testserver/api/v1/zones",
                       headers=headers(binding) | forwarded), 403)
    code = app.state.access_store.create_code("zone-1", clock[0])
    body = {"code": code, "installation_id": IID}
    checked(client.post("http://testserver/api/v1/access/pair", headers=forwarded, json=body), 403)
    checked(client.post("/api/v1/access/pair", json=body), 200)


def test_strict_loopback_may_pair_and_read_without_https(site):
    app, _, clock = site
    with TestClient(app, base_url="http://localhost", client=("127.0.0.1", 12345)) as client:
        code = app.state.access_store.create_code("zone-1", clock[0])
        binding = checked(client.post("/api/v1/access/pair",
            json={"code": code, "installation_id": IID}), 200).json()
        checked(client.get("/api/v1/zones", headers=headers(binding)), 200)


def test_validation_does_not_echo_code_or_credential_and_does_not_consume_code(site):
    app, client, clock = site
    binding = bootstrap(site)
    code = app.state.access_store.create_code("zone-1", clock[0])
    response = checked(client.post("/api/v1/access/pair", json={
        "code": code, "installation_id": "invalid", "credential": binding["credential"]}), 422)
    assert code not in response.text
    assert binding["credential"] not in response.text
    assert all(set(item) == {"loc", "type"} for item in response.json()["detail"])
    checked(client.post("/api/v1/access/pair", json={"code": code, "installation_id": IID}), 200)
    response = checked(client.post("/api/v1/push/pair", headers=headers(binding), json={
        "code": binding["credential"], "installation_id": IID, "fid": "invalid"}), 401)
    assert binding["credential"] not in response.text


@pytest.mark.parametrize("seconds,valid", [(299, True), (300, False), (301, False)])
def test_access_code_expiry_replay_hashes_and_restart(access, seconds, valid):
    code = access.create_code("zone-1", BASE)
    assert re.fullmatch("[A-Z2-7]{8}", code)
    with access.store.connect() as db:
        assert db.execute("SELECT digest FROM site_access_codes").fetchall() == [(access.digest(code),)]
    if valid:
        binding = access.pair(code, IID, BASE + timedelta(seconds=seconds))
        reopened = SiteAccessStore(TelemetryStore(access.store.path))
        assert reopened.authorize(binding["credential"]) == {"installation_id": IID, "zone_id": "zone-1"}
        with access.store.connect() as db:
            assert db.execute("SELECT credential_hash FROM site_access_devices").fetchall() == [
                (access.digest(binding["credential"]),)]
    with pytest.raises(AccessError) as error:
        access.pair(code, IID, BASE + timedelta(seconds=seconds))
    assert (error.value.status, error.value.code) == (400, "invalid_access_code")


def test_access_rate_limit_persists_and_does_not_consume_valid_code(access):
    code = access.create_code("zone-1", BASE)
    for _ in range(10):
        with pytest.raises(AccessError) as error:
            access.pair("NOT_A_CODE", IID, BASE)
        assert (error.value.status, error.value.code) == (400, "invalid_access_code")
    reopened = SiteAccessStore(TelemetryStore(access.store.path))
    with pytest.raises(AccessError) as error:
        reopened.pair(code, IID, BASE + timedelta(seconds=59))
    assert (error.value.status, error.value.code) == (429, "access_rate_limit")
    assert reopened.pair(code, IID, BASE + timedelta(seconds=60))["zone_id"] == "zone-1"


def test_push_pair_requires_sender_and_matching_api_installation(site):
    app, client, _ = site
    binding = bootstrap(site)
    body = {"installation_id": IID, "fid": "a" * 22}
    checked(client.post("/api/v1/push/pair", headers=headers(binding), json=body), 503)
    app.state.push_sender = object()
    checked(client.post("/api/v1/push/pair", headers=headers(binding),
        json=body | {"installation_id": "2ef9b157-1861-4f14-9926-1d19d8f56a5c"}), 403)
    with app.state.store.connect() as db:
        assert db.execute("SELECT installation_id FROM push_devices").fetchall() == []
    assert checked(client.post("/api/v1/push/pair", headers=headers(binding), json=body), 200).json() == binding


@pytest.mark.parametrize("revoke", [False, True])
@pytest.mark.parametrize("inflight", [False, True])
def test_optout_or_revoke_cancels_pending_delivery_but_only_revoke_denies_reads(site, revoke, inflight):
    app, client, clock = site
    binding = bootstrap(site)
    app.state.push_sender = object()
    checked(client.post("/api/v1/push/pair", headers=headers(binding),
        json={"installation_id": IID, "fid": "a" * 22}), 200)
    for seconds in (0, 15, 30):
        clock[0] = BASE + timedelta(seconds=seconds)
        app.state.store.write([Reading(sensor_id="access-air", metric="air_temperature",
            unit="celsius", value=31.0, quality="current", measured_at=clock[0])], clock[0])
    if inflight:
        assert app.state.push_store.claim(clock[0]) is not None
    if revoke:
        app.state.access_store.revoke(IID)
    else:
        checked(client.delete("/api/v1/push/registration", headers=headers(binding)), 200)
    with app.state.store.connect() as db:
        assert db.execute("SELECT enabled,fid FROM push_devices").fetchall() == [(0, None)]
        assert db.execute("SELECT state FROM push_outbox").fetchall() == [("cancelled",)]
        assert db.execute("SELECT revoked FROM site_access_devices").fetchall() == [(int(revoke),)]
    assert app.state.push_store.claim(clock[0]) is None
    for endpoint in ("current", "history"):
        checked(client.get(f"/api/v1/zones/zone-1/{endpoint}", headers=headers(binding)), 401 if revoke else 200)
    checked(client.put("/api/v1/push/registration", headers=headers(binding),
        json={"fid": "b" * 22}), 401 if revoke else 200)


def test_legacy_fcm_credential_is_not_automatically_api_access(site):
    app, client, clock = site
    push = app.state.push_store
    binding = push.pair(push.create_code("zone-1", clock[0]), IID, "a" * 22, clock[0])
    checked(client.get("/api/v1/zones/zone-1/current", headers=headers(binding)), 401)
    with app.state.store.connect() as db:
        assert db.execute("SELECT installation_id FROM site_access_devices").fetchall() == []


def test_concurrent_code_redemption_has_exactly_one_winner(access):
    from concurrent.futures import ThreadPoolExecutor
    code = access.create_code("zone-1", BASE)
    def attempt(installation):
        try:
            return access.pair(code, installation, BASE)
        except AccessError as error:
            return error.code
    with ThreadPoolExecutor(max_workers=2) as executor:
        results = list(executor.map(attempt, [IID, "2ef9b157-1861-4f14-9926-1d19d8f56a5c"]))
    assert sum(isinstance(result, dict) for result in results) == 1
    assert results.count("invalid_access_code") == 1


def test_repair_revokes_previous_credential_and_revocation_survives_restart(access):
    old = access.pair(access.create_code("zone-1", BASE), IID, BASE)
    new = access.pair(access.create_code("zone-1", BASE), IID, BASE)
    with pytest.raises(AccessError) as error:
        access.authorize(old["credential"])
    assert (error.value.code, error.value.status) == ("site_access_required", 401)
    access.revoke(IID)
    reopened = SiteAccessStore(TelemetryStore(access.store.path))
    with pytest.raises(AccessError) as error:
        reopened.authorize(new["credential"])
    assert error.value.status == 401


def test_revocation_between_http_guard_and_push_transaction_cannot_reenable(access):
    binding = access.pair(access.create_code("zone-1", BASE), IID, BASE)
    assert access.authorize(binding["credential"])["installation_id"] == IID
    access.revoke(IID)
    with pytest.raises(PushError) as error:
        PushStore(access.store).register_access(IID, "zone-1", binding["credential"], "a" * 22, BASE)
    assert (error.value.status, error.value.code) == (401, "site_access_required")
    with access.store.connect() as db:
        assert db.execute("SELECT enabled FROM push_devices").fetchall() == []


def test_upgrade_disables_only_legacy_push_without_changing_readings_or_events(access):
    push = PushStore(access.store)
    push.pair(push.create_code("zone-1", BASE), IID, "a" * 22, BASE)
    other = "2ef9b157-1861-4f14-9926-1d19d8f56a5c"
    binding = access.pair(access.create_code("zone-1", BASE), other, BASE)
    push.register_access(other, "zone-1", binding["credential"], "b" * 22, BASE)
    for seconds in (0, 15, 30):
        now = BASE + timedelta(seconds=seconds)
        access.store.write([Reading(sensor_id="upgrade-air", metric="air_temperature", unit="celsius",
                                   value=31.0, quality="current", measured_at=now)], now)
    frame = access.store.frame(now)
    events = access.store.events("zone-1", now)
    access.disable_unenrolled_push()
    with access.store.connect() as db:
        assert db.execute("SELECT installation_id,enabled,fid FROM push_devices ORDER BY installation_id").fetchall() == [
            (other, 1, "b" * 22), (IID, 0, None)]
        assert db.execute("SELECT installation_id,state FROM push_outbox ORDER BY installation_id").fetchall() == [
            (other, "pending"), (IID, "cancelled")]
    assert access.store.frame(now) == frame
    assert access.store.events("zone-1", now) == events

from datetime import datetime, timedelta, timezone
import re
import pytest
from fastapi.testclient import TestClient
from auth_support import AuthorizedTestClient, guarded_push_app
from agro_site.models import Reading
from agro_site.push_store import PushStore, PushError
from agro_site.store import TelemetryStore

BASE = datetime(2026, 10, 12, 12, tzinfo=timezone.utc)
IID = "7924971e-15f1-47d5-9f75-41211e684e39"
FID, NEW_FID = "a" * 22, "b" * 22
def at(seconds): return BASE + timedelta(seconds=seconds)
@pytest.fixture
def push(tmp_path): return PushStore(TelemetryStore(tmp_path / "push.sqlite3"))
def bind(push, iid=IID): return push.pair(push.create_code("zone-1", BASE), iid, FID, BASE)
def write(push, seconds, value=30, zone="zone-1"):
    push.store.write([Reading(sensor_id="qa-air", device_id="qa-device", zone_id=zone,
        metric="air_temperature", unit="celsius", value=value, quality="current", measured_at=at(seconds))], at(seconds))
def activate(push, zone="zone-1"):
    for seconds in (0, 15, 30): write(push, seconds, zone=zone)
def rows(push, sql):
    with push.store.connect() as db: return db.execute(sql).fetchall()

@pytest.mark.parametrize("seconds,valid", [(299, True), (300, False), (301, False)])
def test_code_expiry_and_replay(push, seconds, valid):
    code = push.create_code("zone-1", BASE)
    assert re.fullmatch("[A-Z2-7]{8}", code)
    assert rows(push, "SELECT digest FROM push_codes") == [(PushStore.digest(code),)]
    if valid:
        result = push.pair(code, IID, FID, at(seconds))
        assert (result["installation_id"], result["zone_id"]) == (IID, "zone-1")
        assert rows(push, "SELECT credential_hash FROM push_devices") == [(PushStore.digest(result["credential"]),)]
    with pytest.raises(PushError) as error: push.pair(code, IID, FID, at(seconds))
    assert (error.value.status, error.value.code) == (400, "invalid_pairing_code")

def test_rate_survives_restart_and_does_not_consume_valid_code(push):
    code = push.create_code("zone-1", BASE)
    for _ in range(10):
        with pytest.raises(PushError) as error: push.pair("AAAAAAAA", IID, FID, BASE)
        assert error.value.code == "invalid_pairing_code"
    reopened = PushStore(TelemetryStore(push.store.path))
    with pytest.raises(PushError) as error: reopened.pair(code, IID, FID, at(59))
    assert (error.value.status, error.value.code) == (429, "pairing_rate_limit")
    assert reopened.pair(code, IID, FID, at(60))["zone_id"] == "zone-1"

def test_repair_revokes_old_credential_and_optout_allows_authenticated_reenable(push):
    old = bind(push)["credential"]
    new = bind(push)["credential"]
    with pytest.raises(PushError) as error: push.update(old, NEW_FID, BASE)
    assert (error.value.status, error.value.code) == (401, "invalid_binding")
    push.disable(new)
    assert rows(push, "SELECT enabled,fid FROM push_devices") == [(0, None)]
    push.update(new, NEW_FID, BASE)
    assert rows(push, "SELECT zone_id,enabled,fid FROM push_devices") == [("zone-1", 1, NEW_FID)]

@pytest.mark.parametrize("change", [{"code": "12345678"}, {"installation_id": "not-uuid"}, {"fid": "short"}])
def test_router_rejects_malformed_body_without_registering(push, change):
    app = guarded_push_app(push, object())
    body = dict(code="", installation_id=IID, fid=FID)
    with AuthorizedTestClient(app) as client:
        assert client.post("/api/v1/push/pair", json=body | change).status_code == 422
        assert rows(push, "SELECT installation_id FROM push_devices") == []
        assert client.post("/api/v1/push/pair", json=body).status_code == 200

def test_router_transport_and_unconfigured_guards_preserve_code(push):
    app = guarded_push_app(push, None)
    access = app.state.access_store
    bootstrap = dict(code=access.create_code("zone-1", BASE), installation_id=IID)
    body = dict(installation_id=IID, fid=FID)
    with TestClient(app, base_url="http://testserver") as client:
        response = client.post("/api/v1/access/pair", json=bootstrap)
        assert (response.status_code, response.json()) == (403, {"detail": {"code": "secure_transport_required"}})
    with TestClient(app, base_url="https://testserver") as client:
        paired = client.post("/api/v1/access/pair", json=bootstrap)
        assert paired.status_code == 200
        headers = {"Authorization": f"Bearer {paired.json()['credential']}"}
        response = client.post("/api/v1/push/pair", json=body, headers=headers)
        assert (response.status_code, response.json()) == (503, {"detail": {"code": "push_not_configured"}})
        app.state.push_sender = object()
        assert client.post("/api/v1/push/pair", json=body, headers=headers).status_code == 200
        assert client.put("/api/v1/push/registration", json={"fid": NEW_FID}).status_code == 401
        assert client.delete("/api/v1/push/registration", headers={"Authorization": "Bearer wrong"}).status_code == 401

def test_enqueue_rollback_dedup_fresh_fid_restart_and_lease_ownership(push, monkeypatch):
    credential = bind(push)["credential"]
    write(push, 0); write(push, 15)
    original = PushStore.enqueue
    def broken(db, event): original(db, event); raise RuntimeError("qa-rollback")
    with monkeypatch.context() as scoped:
        scoped.setattr(PushStore, "enqueue", staticmethod(broken))
        with pytest.raises(RuntimeError, match="qa-rollback"): write(push, 30)
    assert rows(push, "SELECT id FROM event_episodes") == rows(push, "SELECT id FROM push_outbox") == []
    write(push, 30); write(push, 45)
    assert len(rows(push, "SELECT id FROM push_outbox")) == 1
    push.update(credential, NEW_FID, at(45))
    first = push.claim(at(45))
    assert (first["fid"], first["attempts"], first["data"]["phase"]) == (NEW_FID, 1, "active")
    assert first["data"]["site_id"] == rows(push, "SELECT value FROM settings WHERE name='site_id'")[0][0]
    reopened = PushStore(TelemetryStore(push.store.path))
    assert reopened.claim(at(164)) is None
    second = reopened.claim(at(165))
    assert second["attempts"] == 2 and second["lease_id"] != first["lease_id"]
    reopened.acknowledge(first)
    assert rows(push, "SELECT state FROM push_outbox") == [("inflight",)]
    reopened.acknowledge(second)
    assert rows(push, "SELECT state FROM push_outbox") == [("sent",)]

def test_backoff_caps_and_twelfth_attempt_is_terminal(push):
    bind(push); activate(push); now = 30
    for attempt, delay in enumerate((10,20,40,80,160,320,640,1280,2560,3600,3600,3600), 1):
        item = push.claim(at(now)); assert item["attempts"] == attempt
        push.fail(item, at(now)); assert push.claim(at(now + delay - 1)) is None
        now += delay
    assert rows(push, "SELECT state FROM push_outbox") == [("failed",)]
    assert push.claim(at(now)) is None

def test_invalid_old_fid_failure_cannot_disable_rotated_fid(push):
    credential = bind(push)["credential"]; activate(push); item = push.claim(at(30))
    push.update(credential, NEW_FID, at(31)); push.fail(item, at(31), invalid_fid=True)
    assert rows(push, "SELECT enabled,fid FROM push_devices") == [(1, NEW_FID)]
    assert push.claim(at(40)) is None
    assert push.claim(at(41))["fid"] == NEW_FID

@pytest.mark.parametrize("mode", ["recovered", "disabled", "expired", "other-zone", "late-pair"])
def test_obsolete_disabled_expired_and_nonrecipient_events_are_not_sent(push, mode):
    binding = None if mode == "late-pair" else bind(push)
    activate(push, zone="zone-2" if mode == "other-zone" else "zone-1"); now = 30
    if mode == "late-pair": bind(push)
    elif mode == "disabled": push.disable(binding["credential"])
    elif mode == "expired": now += 86400
    elif mode == "recovered":
        write(push, 45, 28); write(push, 60, 28)
        item = push.claim(at(60)); assert item["data"]["phase"] == "recovered"
        push.acknowledge(item); now = 60
    assert push.claim(at(now)) is None

def test_repaired_installation_same_fid_has_only_one_active_subscription(push):
    old = bind(push); activate(push)
    new = bind(push, "2ef9b157-1861-4f14-9926-1d19d8f56a5c")
    assert rows(push, "SELECT count(*) FROM push_devices WHERE enabled=1") == [(1,)]
    assert rows(push, "SELECT state FROM push_outbox") == [("cancelled",)]
    assert new["site_id"] == old["site_id"]

def test_dispatcher_acknowledges_acceptance_but_retries_unavailability(push):
    from agro_site.push_delivery import PushDelivery
    bind(push); activate(push)
    class Sender:
        failure = True
        calls = []
        def send(self, fid, data):
            self.calls.append((fid, data["phase"]))
            if self.failure: raise RuntimeError("provider_unavailable")
    sender = Sender()
    delivery = PushDelivery(push, sender, lambda: at(30))
    assert delivery.step()
    assert rows(push, "SELECT state,attempts FROM push_outbox") == [("pending",1)]
    assert not delivery.step()
    sender.failure=False
    assert PushDelivery(push,sender,lambda:at(40)).step()
    assert rows(push, "SELECT state,attempts FROM push_outbox") == [("sent",2)]
    assert sender.calls == [(FID,"active"),(FID,"active")]

def test_dispatcher_invalid_fid_disables_only_that_registration_and_cancels_remaining(push):
    from agro_site.push_delivery import PushDelivery
    from firebase_admin import messaging
    bind(push); activate(push); write(push,45,28); write(push,60,28)
    class Sender:
        def send(self,fid,data): raise messaging.UnregisteredError("qa unregistered")
    assert PushDelivery(push,Sender(),lambda:at(60)).step()
    assert rows(push,"SELECT enabled,fid FROM push_devices") == [(0,None)]
    assert rows(push,"SELECT phase,state FROM push_outbox ORDER BY phase") == [("active","cancelled"),("recovered","failed")]

def test_terminal_outbox_and_expired_codes_are_pruned_after_retention(push):
    bind(push); activate(push)
    item=push.claim(at(30)); push.acknowledge(item)
    push.create_code("zone-1",BASE)
    assert push.claim(at(7*86400+31)) is None
    assert rows(push,"SELECT id FROM push_outbox") == rows(push,"SELECT digest FROM push_codes") == []

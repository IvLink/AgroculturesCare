"""Fixture-only restic roundtrip. Secrets arrive via private stdin, never CLI/files/output.

R2 mode creates a NEW dedicated prefix and leaves its encrypted snapshot for inspection.
No schedule, retention, production DB, repository reuse, prune, or broad remote cleanup.
"""
import argparse
from contextlib import closing
from datetime import datetime, timedelta, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import sqlite3
import subprocess
import sys
from uuid import uuid4

PROJECT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(PROJECT / "server/site_simulator"))
from agro_pico.protocol import parse_sample
from agro_pico.store import PicoStore
from agro_pico.transport import Exchange
from agro_site.access_store import SiteAccessStore, AccessError
from agro_site.backup import create_backup, verify_backup, restore_backup
from agro_site.device_policy import DevicePolicy
from agro_site.device_source import DeviceSource
from agro_site.restore_guard import store_restore_pending
from agro_site.store import TelemetryStore
from r2_probe import configuration

RESTIC_VERSION = "0.19.1"
# Official v0.19.1 Windows/amd64 archive pinned to SHA256 da948ad7...6531de67d.
RESTIC_EXE_SHA256 = "b0dd1fd21eea5d8fe1325f55f7118213c21f36de8a261e04c0624a5ab9fd7830"
BOARD = "0011223344556677"
BASE = datetime(2026, 1, 1, tzinfo=timezone.utc)
POLICY = {"version": 1, "board_id": BOARD, "push_enabled": False, "rules": [
    {"id": "overheat", "threshold": 33.0, "recovery_threshold": 29.0,
     "activation_seconds": 20, "recovery_seconds": 10}],
    "usb": {"timeout_seconds": 15, "activation_seconds": 20, "recovery_seconds": 10}}


class DrillError(Exception):
    pass


def require(condition, code):
    if not condition:
        raise DrillError(code)


def file_hash(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def bundle_hashes(root):
    require(root.is_dir() and not root.is_symlink(), "invalid_bundle_directory")
    require(all(item.is_file() and not item.is_symlink() for item in root.iterdir()), "unexpected_bundle_entry")
    return {item.name: file_hash(item) for item in root.iterdir()}


def query(path, sql):
    with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True)) as db:
        return db.execute(sql).fetchall()


def dumps(path):
    with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True)) as db:
        return list(db.iterdump())


def create_fixture(root):
    source_dir = root / "fixture-source"
    source_dir.mkdir(mode=0o700)
    pico = PicoStore(source_dir / "pico.sqlite3", mode="fixture")
    source = DeviceSource(pico.path, BOARD, "fixture")
    policy = DevicePolicy.model_validate(POLICY)
    policy_file = source_dir / "policy.json"
    policy_file.write_text(policy.model_dump_json(), encoding="utf-8")
    api = TelemetryStore(source_dir / "api.sqlite3", "fixture", BOARD, source.archive.archive_id, policy=policy)
    template = json.loads((PROJECT / "server/pico_receiver/fixtures/uncalibrated-v1.jsonl").read_text())
    last_exchange = None
    for sequence in range(12):
        data = json.loads(json.dumps(template))
        data.update(sequence=sequence, request_id=uuid4().hex)
        air = 35.5 if sequence < 6 else 28.0
        if sequence == 9:
            air = None
        data["readings"]["air_temperature"].update(value=air, status="error" if air is None else "ok")
        if sequence >= 6:
            data["readings"]["soil_moisture"].update(status="ok", value=50.0, raw=35000, dry_raw=50000, wet_raw=20000)
        at = BASE + timedelta(seconds=sequence * 5)
        sample = parse_sample(json.dumps(data).encode(), data["request_id"], BOARD)
        last_exchange = Exchange(sample, at - timedelta(seconds=1), at, 1000)
        require(pico.save(last_exchange), "fixture_frame_rejected")
        source.sync(api, at)
        require(not source.failed, "fixture_import_failed")
    now = BASE + timedelta(seconds=55)
    access = SiteAccessStore(api)
    binding = access.pair(access.create_code("zone-1", now), str(uuid4()), now)
    events = api.events("zone-1", now)
    require(len(events) == 1 and events[0].rule == "overheat" and events[0].state == "recovered", "fixture_event_not_exercised")
    bundle = root / "bundle"
    create_backup(api.path, pico.path, bundle, source="fixture", board_id=BOARD, policy_file=policy_file, clock=lambda: now)
    require(verify_backup(bundle, source="fixture", board_id=BOARD)["verified"], "source_bundle_invalid")
    return pico, api, binding["credential"], last_exchange, now


def isolated_environment(root, password, repository, config=None):
    # Do not inherit RESTIC_*, AWS_* profiles/session tokens, cloud keys, password commands,
    # TLS bypass/custom certificates, or arbitrary proxy variables from the parent session.
    allowed = {"SYSTEMROOT", "WINDIR", "PATH", "PATHEXT", "COMSPEC", "USERPROFILE", "HOME", "LOCALAPPDATA", "APPDATA", "LANG", "TZ"}
    env = {key: value for key, value in os.environ.items() if key.upper() in allowed}
    env.update(RESTIC_PASSWORD=password, RESTIC_REPOSITORY=repository, TMP=str(root / "tmp"),
               TEMP=str(root / "tmp"), TMPDIR=str(root / "tmp"))
    if config is not None:
        env.update(AWS_ACCESS_KEY_ID=config["access_key_id"], AWS_SECRET_ACCESS_KEY=config["secret_access_key"], AWS_DEFAULT_REGION="auto")
    return env


class Restic:
    def __init__(self, executable, root, password, config, remote):
        self.executable, self.root, self.config = executable, root, config
        self.remote, self.password = remote, password
        run_id = root.name.removeprefix("restic-fixture-")
        require(bool(re.fullmatch(r"[0-9a-f]{32}", run_id)), "invalid_run_directory_name")
        self.prefix = f"fixture-restic-drill/{run_id}"
        self.repository = (f"s3:{config['endpoint'].rstrip('/')}/{config['bucket']}/{self.prefix}"
                           if remote else str(root / "local-restic-repository"))

    def run(self, step, arguments, *, password=None, expected_exit=0):
        require(step in {"preflight", "init", "backup", "snapshots", "check", "wrong_password", "restore"}, "invalid_restic_step")
        env = isolated_environment(self.root, self.password if password is None else password,
                                   self.repository, self.config if self.remote else None)
        command = [str(self.executable), "--json", "--no-cache"]
        if self.remote:
            command += ["-o", "s3.region=auto", "-o", "s3.connections=2"]
        command += arguments
        try:
            result = subprocess.run(command, cwd=self.root, env=env, stdin=subprocess.DEVNULL,
                                    capture_output=True, timeout=240)
        except subprocess.TimeoutExpired:
            raise DrillError(f"restic_{step}_timeout_remote_state_unconfirmed") from None
        finally:
            env.clear()
        # Never echo restic stdout/stderr, args with endpoints, or provider error bodies.
        require(result.returncode == expected_exit, f"restic_{step}_exit_{result.returncode}")
        require(len(result.stdout) <= 1024 * 1024, "restic_report_too_large")
        return result.stdout.decode("utf-8")


def verify_restored(root, original_pico, original_api, old_credential, last_exchange, now):
    downloaded = root / "downloaded" / "bundle"
    require(bundle_hashes(downloaded) == bundle_hashes(root / "bundle"), "downloaded_bundle_not_identical")
    require(verify_backup(downloaded, source="fixture", board_id=BOARD)["verified"], "downloaded_bundle_invalid")
    target = root / "restored-pair"
    report = restore_backup(downloaded, target, source="fixture", board_id=BOARD, clock=lambda: now)
    pico = PicoStore(target / "pico.sqlite3", mode="fixture")
    source = DeviceSource(pico.path, BOARD, "fixture")
    api = TelemetryStore(target / "api.sqlite3", "fixture", BOARD, source.archive.archive_id,
                         policy=DevicePolicy.model_validate(POLICY))
    for table in ("current_readings", "measurements", "event_rule_states", "event_episodes"):
        require(query(api.path, f'SELECT * FROM "{table}" ORDER BY 1') ==
                query(original_api.path, f'SELECT * FROM "{table}" ORDER BY 1'), f"restored_{table}_changed")
    for table in ("receiver_meta", "sessions", "frames"):
        require(query(pico.path, f'SELECT * FROM "{table}" ORDER BY 1') ==
                query(original_pico.path, f'SELECT * FROM "{table}" ORDER BY 1'), f"restored_{table}_changed")
    require(api.device_cursor() == original_api.device_cursor() == 12 and api.device_received() == original_api.device_received(), "restored_cursor_or_receipt_changed")
    require(store_restore_pending(api) and report["push_review_required"], "restore_review_missing")
    require(query(api.path, "SELECT count(*) FROM push_outbox") == [(0,)], "fixture_has_push_outbox")
    try:
        SiteAccessStore(api).authorize(old_credential)
    except AccessError:
        pass
    else:
        raise DrillError("default_restore_did_not_revoke_access")
    require(not pico.save(last_exchange), "restored_sequence_replay_accepted")
    before = api.frame(now, 168)
    source.sync(api, now)
    require(not source.failed and api.frame(now, 168) == before and store_restore_pending(api), "restored_catchup_replayed_or_released_review")
    return {"downloaded_bundle_identical": True, "restored_values_times_history_events_ledger": True,
            "original_access_revoked": True, "sequence_replay_rejected": True, "push_quarantine_retained": True,
            "restored_cursor": api.device_cursor(), "history_rows": query(api.path, "SELECT count(*) FROM measurements")[0][0]}


def run_drill(root, executable, password, config, *, remote=True):
    require(root.is_dir() and not root.is_symlink() and not any(root.iterdir()), "new_empty_private_directory_required")
    for parent in (root, *root.parents):
        require(not (parent / ".git").exists() and not re.match(r"^OneDrive($| - )", parent.name, re.I), "unsafe_drill_directory")
        require(not parent.is_symlink() and not getattr(parent.stat(), "st_file_attributes", 0) & 0x400, "unsafe_drill_directory")
    require(len(password) >= 32 and len(password) <= 1024 and not re.search(r"[\x00-\x1f\x7f]", password), "invalid_password")
    require(executable.is_file() and file_hash(executable) == RESTIC_EXE_SHA256, "unverified_restic_binary")
    # Configuration is validated even for local-only synthetic integration runs.
    config = configuration(json.dumps(config), "agroai-backups")
    restic = Restic(executable, root, password, config, remote)
    result = {"ok": False, "source": "fixture", "backend": "r2" if remote else "local-test",
              "restic_version": RESTIC_VERSION, "repository_prefix": restic.prefix,
              "repository_retained": remote, "schedule_or_retention_enabled": False, "production_data_used": False}
    stage = "fixture_create"
    try:
        (root / "tmp").mkdir(mode=0o700)
        (root / "run.json").write_text(json.dumps({"format": "agroai-restic-fixture-drill", "source": "fixture", "prefix": restic.prefix}), encoding="utf-8")
        pico, api, credential, last_exchange, now = create_fixture(root)
        source_before = [dumps(pico.path), dumps(api.path)]
        bundle_before = bundle_hashes(root / "bundle")
        require(set(bundle_before) == {"api.sqlite3", "pico.sqlite3", "manifest.json", "device-policy.json"}, "unexpected_backup_files")
        stage = "repository_preflight"
        restic.run("preflight", ["cat", "config"], expected_exit=10)
        stage = "repository_init"
        initialized = json.loads(restic.run("init", ["init", "--repository-version", "2"]))
        require(initialized.get("message_type") == "initialized", "restic_init_report_invalid")
        stage = "encrypted_backup"
        lines = restic.run("backup", ["backup", "--host", "agroai-fixture-drill", "--tag", "fixture-only", "bundle"]).splitlines()
        summaries = [json.loads(line) for line in lines if json.loads(line).get("message_type") == "summary"]
        require(len(summaries) == 1 and summaries[0].get("total_files_processed") == 4, "restic_backup_report_invalid")
        snapshot_id = summaries[0].get("snapshot_id", "")
        require(bool(re.fullmatch(r"[0-9a-f]{64}", snapshot_id)), "restic_snapshot_id_invalid")
        snapshots = json.loads(restic.run("snapshots", ["snapshots"]))
        require(len(snapshots) == 1 and snapshots[0].get("id") == snapshot_id, "unexpected_repository_snapshot")
        stage = "encrypted_data_check"
        restic.run("check", ["check", "--read-data"])
        stage = "wrong_password_rejection"
        restic.run("wrong_password", ["snapshots"], password=secrets.token_urlsafe(48), expected_exit=12)
        stage = "remote_download"
        restic.run("restore", ["restore", snapshot_id, "--target", str(root / "downloaded"), "--verify"])
        stage = "pair_restore_validation"
        result.update(verify_restored(root, pico, api, credential, last_exchange, now))
        require([dumps(pico.path), dumps(api.path)] == source_before and bundle_hashes(root / "bundle") == bundle_before,
                "original_fixture_or_bundle_modified")
        result.update(ok=True, snapshot_id=snapshot_id, encrypted_data_check=True, wrong_password_rejected=True,
                      original_fixture_unchanged=True, acquisition_frames=12, synthetic_last_received_utc=now.isoformat())
    except Exception as error:
        result.update(stage=stage, error=str(error) if isinstance(error, DrillError) else "local_or_remote_drill_failure")
    # Status only. No password, access keys, endpoint/account ID, credential hashes, or raw provider errors.
    with (root / "result.json").open("x", encoding="utf-8") as stream:
        json.dump(result, stream, indent=2)
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-root", type=Path, required=True)
    parser.add_argument("--restic", type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        text = sys.stdin.read(32769)
        require(len(text) <= 32768, "oversize_private_input")
        data = json.loads(text)
        require(type(data) is dict and set(data) == {"s3", "password"}, "invalid_private_input")
        require(type(data["password"]) is str, "invalid_password")
        result = run_drill(args.run_root.absolute(), args.restic.resolve(), data["password"], data["s3"])
    except Exception:
        result = {"ok": False, "error": "invalid_local_drill_setup"}
    print(json.dumps(result, separators=(",", ":")))
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())

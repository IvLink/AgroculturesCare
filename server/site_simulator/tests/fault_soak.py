"""Fixture-only multiprocess SQLite fault/soak. No serial, HTTP or Firebase imports.

Run from server/site_simulator with its venv; output must be a NEW directory outside Git.
Synthetic UTC advances separately from the measured wall-clock duration.
"""
import argparse
from contextlib import closing, contextmanager
from datetime import datetime, timedelta, timezone
import hashlib
import json
from pathlib import Path
import queue
import random
import sqlite3
import subprocess
import sys
import threading
import time
from uuid import uuid4

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from agro_pico.protocol import parse_sample
from agro_pico.store import PicoStore
from agro_pico.transport import Exchange
from agro_site.backup import create_backup, verify_backup, restore_backup, approve_restore
from agro_site.device_policy import DevicePolicy
from agro_site.device_source import DeviceSource
from agro_site.models import Reading
from agro_site.restore_guard import store_restore_pending
from agro_site.store import TelemetryStore, utc_text

BOARD = "0011223344556677"
BASE = datetime(2026, 1, 1, tzinfo=timezone.utc)
TEMPLATE = Path(__file__).resolve().parents[2] / "pico_receiver/fixtures/uncalibrated-v1.jsonl"
MARKER = {"format": "agro-fixture-fault-soak", "version": 1, "source": "fixture", "board_id": BOARD}
POLICY = {"version": 1, "board_id": BOARD, "push_enabled": False, "rules": [
    {"id": "overheat", "threshold": 33.0, "recovery_threshold": 29.0,
     "activation_seconds": 20, "recovery_seconds": 10}],
    "usb": {"timeout_seconds": 15, "activation_seconds": 20, "recovery_seconds": 10}}
ACTIONS = ("append", "backlog", "duplicate", "new_boot", "gap", "corrupt",
           "crash_frame", "crash_ledger", "crash_readings", "crash_cursor",
           "lost_ack", "backup", "checkpoint")


def require(condition, code):
    if not condition:
        raise AssertionError(code)


def private_output(path):
    root = Path(path).absolute()
    resolved = root.resolve()
    require(root.parent.is_dir() and not root.is_symlink(), "new_private_parent_required")
    require(not any((parent / ".git").exists() for parent in (resolved, *resolved.parents)), "output_inside_git")
    root.mkdir(mode=0o700)  # Exclusive; never touch an existing output tree.
    (root / "fixture-run.json").write_text(json.dumps(MARKER), encoding="utf-8")
    return root


def open_pair(root):
    require(not root.is_symlink() and json.loads((root / "fixture-run.json").read_text()) == MARKER,
            "fixture_marker_required")
    for name in ("pico.sqlite3", "api.sqlite3"):
        require(not (root / name).is_symlink(), "symlink_database_refused")
    pico = PicoStore(root / "pico.sqlite3", mode="fixture")
    source = DeviceSource(pico.path, BOARD, "fixture")
    policy = DevicePolicy.model_validate(POLICY)
    api = TelemetryStore(root / "api.sqlite3", "fixture", BOARD, source.archive.archive_id, policy=policy)
    return pico, source, api


def exchange(record):
    data = json.loads(TEMPLATE.read_text(encoding="utf-8"))
    data.update(boot_id=record["boot"], sequence=record["sequence"], request_id=record["nonce"])
    data["readings"]["air_temperature"].update(
        value=record["air"], status="error" if record["air"] is None else "ok")
    at = datetime.fromisoformat(record["at"])
    return Exchange(parse_sample(json.dumps(data).encode(), record["nonce"], BOARD),
                    at - timedelta(seconds=1), at, 1000)


def signal_and_wait():
    print("transaction_ready", flush=True)
    # The controller kills us. EOF or accidental input must NEVER commit the trapped transaction.
    sys.stdin.buffer.read(1)
    raise RuntimeError("fault_worker_released_without_kill")


def trap(store, statement):
    original = store.connect

    class Connection:
        def __init__(self, db):
            self.db = db

        def execute(self, sql, *args):
            result = self.db.execute(sql, *args)
            if sql.startswith(statement):
                signal_and_wait()
            return result

    @contextmanager
    def connect():
        with original() as db:
            yield Connection(db)

    store.connect = connect


def worker(root, request):
    pico, source, api = open_pair(root)
    action = request["action"]
    if action.startswith("crash_"):
        statements = {"crash_frame": (pico, "INSERT INTO frames("),
                      "crash_ledger": (pico, "INSERT OR REPLACE INTO sessions"),
                      "crash_readings": (api, "INSERT OR REPLACE INTO current_readings"),
                      "crash_cursor": (api, "UPDATE settings SET value=? WHERE name='pico_cursor'")}
        trap(*statements[action])
    if action in ("append", "crash_frame", "crash_ledger", "lost_ack"):
        accepted = [pico.save(exchange(record)) for record in request["records"]]
        if action == "lost_ack":
            signal_and_wait()  # Commit succeeded; controller never receives its acknowledgement.
        return {"accepted": accepted}
    source.sync(api, datetime.fromisoformat(request["now"]))
    return {"failed": source.failed, "cursor": api.device_cursor()}


def child(root, action, *, records=(), now=None, kill=False):
    request = {"action": action, "records": records, "now": now.isoformat() if now else None}
    process = subprocess.Popen([sys.executable, str(Path(__file__).resolve()), "--worker", str(root),
                                "--request", json.dumps(request)],
                               stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    try:
        if kill:
            ready = queue.Queue()
            threading.Thread(target=lambda: ready.put(process.stdout.readline()), daemon=True).start()
            require(ready.get(timeout=20).strip() == "transaction_ready", "child_did_not_reach_fault_point")
            require(process.poll() is None, "child_exited_before_kill")
            process.kill()
            process.communicate(timeout=10)
            require(process.returncode != 0, "fault_worker_not_killed")
            return
        stdout, _ = process.communicate(timeout=30)
        require(process.returncode == 0, "worker_failed")
        return json.loads(stdout)
    finally:
        if process.poll() is None:
            process.kill()
            process.communicate(timeout=10)
        for pipe in (process.stdin, process.stdout, process.stderr):
            if pipe:
                pipe.close()


def query(path, sql):
    with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True)) as db:
        return db.execute(sql).fetchall()


def dump(path):
    with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True)) as db:
        return list(db.iterdump())


def expected_readings(record):
    sample = json.loads(exchange(record).sample.payload)
    device = "pico-fixture-" + BOARD
    return [Reading(sensor_id=f"{device}-{metric}", device_id=device, metric=metric,
                    unit=value["unit"], value=value["value"], measured_at=datetime.fromisoformat(record["at"]),
                    quality={"ok": "current", "error": "error", "uncalibrated": "uncalibrated"}[value["status"]],
                    raw=value.get("raw"), dry_raw=value.get("dry_raw"), wet_raw=value.get("wet_raw"))
            for metric, value in sample["readings"].items()]


def verify_oracle(root, records, now):
    """No call to DeviceSource to derive expected results: compare every retained raw row."""
    pico, api = root / "pico.sqlite3", root / "api.sqlite3"
    frames = query(pico, "SELECT boot_id,sequence,received_at,payload FROM frames ORDER BY id")
    require([(boot, seq, at) for boot, seq, at, _ in frames] ==
            [(row["boot"], row["sequence"], row["at"]) for row in records], "acquisition_oracle_mismatch")
    require([payload for _, _, _, payload in frames] == [exchange(row).sample.payload for row in records],
            "acquisition_payload_changed")
    ledger = {}
    for record in records:
        ledger[record["boot"]] = record["sequence"]
    require(query(pico, "SELECT boot_id,sequence FROM sessions ORDER BY boot_id") == sorted(ledger.items()),
            "sequence_ledger_mismatch")
    require(query(api, "SELECT value FROM settings WHERE name='pico_cursor'") == [(str(len(records)),)],
            "cursor_not_exactly_caught_up")
    expected = [reading for row in records for reading in expected_readings(row)
                if reading.value is not None and reading.measured_at >= now - timedelta(days=7)]
    expected_history = sorted((item.sensor_id, utc_text(item.measured_at), item.model_dump_json()) for item in expected)
    require(query(api, "SELECT sensor_id,measured_at,payload FROM measurements ORDER BY sensor_id,measured_at") ==
            expected_history, "history_value_or_time_changed")
    expected_current = sorted((item.sensor_id, item.model_dump_json()) for item in expected_readings(records[-1]))
    require(query(api, "SELECT sensor_id,payload FROM current_readings ORDER BY sensor_id") == expected_current,
            "current_value_or_time_changed")
    require(query(api, "SELECT value FROM settings WHERE name='pico_received'") == [(records[-1]["at"],)],
            "receipt_was_invented")
    require(query(api, "SELECT count(*) FROM push_outbox") == [(0,)], "fixture_created_push")
    for path in (pico, api):
        require(query(path, "PRAGMA integrity_check") == [("ok",)], "integrity_failed")
        require(query(path, "PRAGMA foreign_key_check") == [], "foreign_key_failed")


class Soak:
    def __init__(self, root, seed):
        self.root, self.random = root, random.Random(seed)
        self.now, self.sequence, self.boot = BASE, 0, f"{seed:032x}"
        self.records, self.counts = [], {action: 0 for action in ACTIONS}
        self.rounds = self.children = self.kills = self.backups = 0
        open_pair(root)
        (root / "policy.json").write_text(json.dumps(POLICY), encoding="utf-8")

    def run_child(self, action, **kwargs):
        self.children += 1
        if kwargs.get("kill"):
            self.kills += 1
        return child(self.root, action, now=self.now, **kwargs)

    def record(self):
        self.now += timedelta(seconds=5)
        result = {"at": self.now.isoformat(), "sequence": self.sequence, "boot": self.boot,
                  "nonce": f"{self.random.getrandbits(128):032x}",
                  "air": self.random.choice([35.5, 35.5, 28.0, 23.75, None])}
        self.sequence += 1
        return result

    def append(self, count=1):
        records = [self.record() for _ in range(count)]
        require(self.run_child("append", records=records)["accepted"] == [True] * count, "new_frame_rejected")
        self.records.extend(records)

    def sync(self):
        result = self.run_child("sync")
        require(not result["failed"] and result["cursor"] == len(self.records), "catchup_failed")

    def round(self, action):
        self.counts[action] += 1
        if action in ("append", "backlog"):
            self.append(1 if action == "append" else self.random.randint(2, 8))
        elif action == "new_boot":
            self.boot, self.sequence = f"{self.random.getrandbits(128):032x}", 0
            self.append()
        elif action == "duplicate":
            require(self.run_child("append", records=[self.random.choice(self.records)])["accepted"] == [False],
                    "replayed_frame_accepted")
        elif action == "gap":
            before = query(self.root / "api.sqlite3", "SELECT * FROM current_readings ORDER BY sensor_id")
            self.now += timedelta(seconds=65)
            self.sync()
            require(query(self.root / "api.sqlite3", "SELECT * FROM current_readings ORDER BY sensor_id") == before,
                    "gap_overwrote_last_readings")
        elif action == "corrupt":
            self.append()
            api = self.root / "api.sqlite3"
            before = (query(api, "SELECT * FROM current_readings ORDER BY sensor_id"),
                      query(api, "SELECT * FROM measurements ORDER BY sensor_id,measured_at"),
                      query(api, "SELECT value FROM settings WHERE name IN ('pico_cursor','pico_received') ORDER BY name"))
            with closing(sqlite3.connect(self.root / "pico.sqlite3")) as db:
                payload = db.execute("SELECT payload FROM frames ORDER BY id DESC LIMIT 1").fetchone()[0]
                with db:
                    db.execute("UPDATE frames SET payload='{}' WHERE id=?", (len(self.records),))
                require(self.run_child("sync")["failed"], "corrupt_frame_imported")
                after = (query(api, "SELECT * FROM current_readings ORDER BY sensor_id"),
                         query(api, "SELECT * FROM measurements ORDER BY sensor_id,measured_at"),
                         query(api, "SELECT value FROM settings WHERE name IN ('pico_cursor','pico_received') ORDER BY name"))
                require(before == after, "failed_import_changed_measurements_or_cursor")
                with db:
                    db.execute("UPDATE frames SET payload=? WHERE id=?", (payload, len(self.records)))
        elif action in ("crash_frame", "crash_ledger", "lost_ack"):
            record = self.record()
            path = self.root / "pico.sqlite3"
            before = dump(path)
            self.run_child(action, records=[record], kill=True)
            if action == "lost_ack":
                self.records.append(record)
                require(self.run_child("append", records=[record])["accepted"] == [False], "lost_ack_was_not_deduplicated")
            else:
                require(dump(path) == before, "acquisition_kill_partially_committed")
                require(self.run_child("append", records=[record])["accepted"] == [True], "rolled_back_frame_cannot_retry")
                self.records.append(record)
        elif action in ("crash_readings", "crash_cursor"):
            self.append()
            path = self.root / "api.sqlite3"
            before = dump(path)
            self.run_child(action, kill=True)
            require(dump(path) == before, "api_kill_partially_committed")
        elif action == "backup":
            self.backup()
        elif action == "checkpoint":
            for name in ("api.sqlite3", "pico.sqlite3"):
                with closing(sqlite3.connect(self.root / name)) as db:
                    require(db.execute("PRAGMA wal_checkpoint(TRUNCATE)").fetchone()[0] == 0, "checkpoint_busy")
            # Exercise API rollback journals AND WAL, rather than claiming one proves both.
            with closing(sqlite3.connect(self.root / "api.sqlite3")) as db:
                mode = db.execute("PRAGMA journal_mode").fetchone()[0]
                db.execute("PRAGMA journal_mode=" + ("WAL" if mode == "delete" else "DELETE"))
        self.sync()
        verify_oracle(self.root, self.records, self.now)
        self.rounds += 1

    def backup(self):
        # Save with an unimported suffix; restore must preserve the old cursor and catch up exactly once.
        self.append(2)
        number = self.backups
        bundle, target = self.root / f"bundle-{number}", self.root / f"restore-{number}"
        created = create_backup(self.root / "api.sqlite3", self.root / "pico.sqlite3", bundle,
                                source="fixture", board_id=BOARD, policy_file=self.root / "policy.json", clock=lambda: self.now)
        require(created["api_cursor"] < created["acquisition_max_id"], "backup_had_no_backlog")
        require(verify_backup(bundle, source="fixture", board_id=BOARD)["verified"], "backup_verification_failed")
        before = {path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in bundle.iterdir()}
        report = restore_backup(bundle, target, source="fixture", board_id=BOARD, clock=lambda: self.now)
        pico = PicoStore(target / "pico.sqlite3", mode="fixture")
        source = DeviceSource(pico.path, BOARD, "fixture")
        api = TelemetryStore(target / "api.sqlite3", "fixture", BOARD, source.archive.archive_id,
                             policy=DevicePolicy.model_validate(POLICY))
        source.sync(api, self.now)
        require(not source.failed and store_restore_pending(api), "restore_catchup_or_review_failed")
        verify_oracle(target, self.records, self.now)
        before_api = dump(api.path)
        source.sync(api, self.now)
        require(dump(api.path) == before_api, "catchup_replayed_state")
        try:
            approve_restore(api.path, pico.path, source="fixture", board_id=BOARD,
                            restore_id=report["restore_id"], policy_file=target / "device-policy.json", clock=lambda: self.now)
        except ValueError as error:
            require(str(error) == "fresh_caught_up_receiver_required", "unexpected_approval_failure")
        else:
            raise AssertionError("backup_suffix_bypassed_post_restore_review")
        # A genuinely later synthetic receipt in the restored archive, not in the original.
        record = {**self.records[-1], "sequence": self.sequence,
                  "at": (self.now + timedelta(seconds=5)).isoformat(), "nonce": uuid4().hex}
        require(pico.save(exchange(record)), "post_restore_frame_rejected")
        restored_now = datetime.fromisoformat(record["at"])
        source.sync(api, restored_now)
        approve_restore(api.path, pico.path, source="fixture", board_id=BOARD,
                        restore_id=report["restore_id"], policy_file=target / "device-policy.json", clock=lambda: restored_now)
        require(not store_restore_pending(api), "review_not_released")
        verify_oracle(target, [*self.records, record], restored_now)
        require(before == {path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in bundle.iterdir()},
                "bundle_changed_during_restore")
        self.backups += 1


def run(root, *, seconds, seed, max_rounds=None):
    started = time.monotonic()
    soak = Soak(root, seed)
    soak.append()
    soak.sync()
    try:
        while time.monotonic() - started < seconds and (max_rounds is None or soak.rounds < max_rounds):
            actions = list(ACTIONS)
            soak.random.shuffle(actions)
            for action in actions:
                soak.round(action)
                if time.monotonic() - started >= seconds or (max_rounds is not None and soak.rounds >= max_rounds):
                    break
        verify_oracle(root, soak.records, soak.now)
        result = {"ok": True, "source": "fixture", "seed": seed, "wall_seconds": round(time.monotonic() - started, 3),
                  "rounds": soak.rounds, "child_processes": soak.children, "forced_kills": soak.kills,
                  "backup_restore_cycles": soak.backups, "frames": len(soak.records), "actions": soak.counts,
                  "synthetic_first_utc": BASE.isoformat(), "synthetic_last_utc": soak.now.isoformat(),
                  "hardware_usb_http_firebase_used": False}
        (root / "result.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
        return result
    except BaseException as error:
        (root / "failure.json").write_text(json.dumps({"ok": False, "kind": type(error).__name__,
            "rounds_completed": soak.rounds, "actions": soak.counts}), encoding="utf-8")
        raise


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--seconds", type=int, default=600)
    parser.add_argument("--seed", type=int, default=20261020)
    parser.add_argument("--rounds", type=int, help="Optional quick-smoke round limit; not a long soak")
    parser.add_argument("--worker", type=Path, help=argparse.SUPPRESS)
    parser.add_argument("--request", help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    if args.worker is not None:
        print(json.dumps(worker(args.worker.resolve(), json.loads(args.request))), flush=True)
        return 0
    require(args.output is not None and 1 <= args.seconds <= 86400 and 0 <= args.seed < 2**128
            and (args.rounds is None or args.rounds > 0), "invalid_soak_arguments")
    print(json.dumps(run(private_output(args.output), seconds=args.seconds, seed=args.seed, max_rounds=args.rounds)))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

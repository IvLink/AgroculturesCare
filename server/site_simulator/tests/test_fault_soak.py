"""Fast regression for the soak harness; this is not the timed acceptance run."""
from contextlib import closing
import json
from pathlib import Path
import sqlite3
import subprocess
import sys

import pytest
import fault_soak


@pytest.fixture(scope="module")
def smoke(tmp_path_factory):
    root = tmp_path_factory.mktemp("soak-parent") / "isolated-run"
    fault_soak.private_output(root)
    result = fault_soak.run(root, seconds=120, seed=20261020, max_rounds=len(fault_soak.ACTIONS))
    return root, result


def test_one_shuffled_cycle_kills_actual_workers_and_checks_every_action(smoke):
    root, result = smoke
    assert result["ok"] and result["source"] == "fixture"
    assert result["rounds"] == len(fault_soak.ACTIONS)
    assert result["actions"] == dict.fromkeys(fault_soak.ACTIONS, 1)
    assert result["forced_kills"] == 5
    assert result["backup_restore_cycles"] == 1
    assert result["child_processes"] > result["rounds"]
    assert result["hardware_usb_http_firebase_used"] is False
    assert not (root / "failure.json").exists()
    assert json.loads((root / "result.json").read_text()) == result


def test_private_output_never_overwrites_a_directory_or_writes_into_git(tmp_path):
    root = tmp_path / "existing"
    root.mkdir()
    sentinel = root / "mine.txt"
    sentinel.write_text("retain")
    with pytest.raises(FileExistsError):
        fault_soak.private_output(root)
    assert sentinel.read_text() == "retain"
    checkout = tmp_path / "checkout"
    checkout.mkdir()
    (checkout / ".git").write_text("gitdir: elsewhere")
    with pytest.raises(AssertionError, match="output_inside_git"):
        fault_soak.private_output(checkout / "output")
    assert not (checkout / "output").exists()


def test_worker_refuses_unmarked_or_nonfixture_tree(tmp_path):
    with pytest.raises(FileNotFoundError):
        fault_soak.open_pair(tmp_path)
    (tmp_path / "fixture-run.json").write_text(json.dumps({**fault_soak.MARKER, "source": "device"}))
    with pytest.raises(AssertionError, match="fixture_marker_required"):
        fault_soak.open_pair(tmp_path)
    assert not (tmp_path / "pico.sqlite3").exists()
    assert not (tmp_path / "api.sqlite3").exists()


@pytest.mark.parametrize("database,sql,reason", [
    ("pico", "UPDATE frames SET payload='{}' WHERE id=1", "acquisition_payload_changed"),
    ("pico", "UPDATE frames SET received_at='2000-01-01T00:00:00+00:00' WHERE id=1", "acquisition_oracle_mismatch"),
    ("pico", "UPDATE sessions SET sequence=sequence+1", "sequence_ledger_mismatch"),
    ("api", "UPDATE settings SET value='0' WHERE name='pico_cursor'", "cursor_not_exactly_caught_up"),
    ("api", "DELETE FROM measurements", "history_value_or_time_changed"),
    ("api", "UPDATE measurements SET payload=replace(payload,'23.75','24.75')", "history_value_or_time_changed"),
    ("api", "DELETE FROM current_readings", "current_value_or_time_changed"),
    ("api", "UPDATE settings SET value='2000-01-01T00:00:00+00:00' WHERE name='pico_received'", "receipt_was_invented"),
])
def test_oracle_rejects_real_mutations_not_just_counts(tmp_path, database, sql, reason):
    root = fault_soak.private_output(tmp_path / "oracle-test")
    soak = fault_soak.Soak(root, 7)
    # Force known values so replacing them cannot be a vacuous mutation.
    record = soak.record()
    record["air"] = 23.75
    assert soak.run_child("append", records=[record])["accepted"] == [True]
    soak.records.append(record)
    soak.sync()
    fault_soak.verify_oracle(root, soak.records, soak.now)
    with closing(sqlite3.connect(root / f"{database}.sqlite3")) as db:
        with db:
            db.execute(sql)
    with pytest.raises(AssertionError, match=reason):
        fault_soak.verify_oracle(root, soak.records, soak.now)


def test_harness_does_not_import_network_or_firebase_clients():
    script = Path(fault_soak.__file__).resolve()
    code = ("import runpy,sys; runpy.run_path(sys.argv[1],run_name='not_main'); "
            "assert not any(name in sys.modules for name in "
            "('firebase_admin','agro_site.app','serial','httpx','requests'))")
    result = subprocess.run([sys.executable, "-c", code, str(script)], capture_output=True, timeout=30)
    assert result.returncode == 0

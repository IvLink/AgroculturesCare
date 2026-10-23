"""Synthetic passwords and fixture DB only. Local real-restic integration is opt-in.

AGROAI_TEST_RESTIC / AGROAI_TEST_PARENT are non-secret local test paths, never R2 keys.
"""
from pathlib import Path
import json
import os
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from uuid import uuid4

import restic_fixture_drill as drill


def fake_config():
    return {"format": "agroai-r2-s3-credentials", "version": 1, "account_id": "1" * 32,
            "bucket": "agroai-backups", "endpoint": "https://" + "1" * 32 + ".r2.cloudflarestorage.com",
            "access_key_id": "2" * 32, "secret_access_key": "3" * 64}


class DrillTests(unittest.TestCase):
    def setUp(self):
        parent = os.environ.get("AGROAI_TEST_PARENT")
        self.temp = tempfile.TemporaryDirectory(prefix="restic-unit-", dir=parent)
        self.parent = Path(self.temp.name)
        self.root = self.parent / ("restic-fixture-" + uuid4().hex)
        self.root.mkdir()
        self.password = "synthetic-only-" + "x" * 32
        self.binary = self.parent / "restic.exe"
        self.binary.write_bytes(b"untrusted-fake-executable")

    def tearDown(self):
        # Only this test's newly generated synthetic directory. Never the user's credential vault.
        self.temp.cleanup()

    def fixture(self):
        return drill.create_fixture(self.root)

    def test_fixture_exercises_history_events_error_calibration_and_fake_access(self):
        pico, api, credential, _, now = self.fixture()
        self.assertEqual(api.device_cursor(), 12)
        self.assertEqual(drill.query(pico.path, "SELECT count(*) FROM frames"), [(12,)])
        events = api.events("zone-1", now)
        self.assertEqual([(event.rule, event.state) for event in events], [("overheat", "recovered")])
        self.assertEqual(drill.SiteAccessStore(api).authorize(credential)["zone_id"], "zone-1")
        self.assertEqual(len(drill.bundle_hashes(self.root / "bundle")), 4)

    def test_downloaded_pair_preserves_exact_rows_and_replays_nothing(self):
        pico, api, credential, exchange, now = self.fixture()
        before = [drill.dumps(pico.path), drill.dumps(api.path)]
        (self.root / "downloaded").mkdir()
        shutil.copytree(self.root / "bundle", self.root / "downloaded/bundle")
        result = drill.verify_restored(self.root, pico, api, credential, exchange, now)
        self.assertTrue(result["restored_values_times_history_events_ledger"])
        self.assertTrue(result["original_access_revoked"])
        self.assertTrue(result["push_quarantine_retained"])
        self.assertTrue(result["sequence_replay_rejected"])
        self.assertEqual(result["restored_cursor"], 12)
        self.assertEqual(before, [drill.dumps(pico.path), drill.dumps(api.path)])

    def test_corrupted_download_is_rejected_before_pair_restore(self):
        pico, api, credential, exchange, now = self.fixture()
        (self.root / "downloaded").mkdir()
        shutil.copytree(self.root / "bundle", self.root / "downloaded/bundle")
        path = self.root / "downloaded/bundle/pico.sqlite3"
        path.write_bytes(path.read_bytes() + b"corruption")
        with self.assertRaisesRegex(drill.DrillError, "downloaded_bundle_not_identical"):
            drill.verify_restored(self.root, pico, api, credential, exchange, now)
        self.assertFalse((self.root / "restored-pair").exists())

    def test_environment_drops_inherited_password_files_cloud_keys_and_tls_bypass(self):
        unsafe = {"RESTIC_PASSWORD_FILE": "foreign-file", "AWS_SESSION_TOKEN": "foreign-token",
                  "RESTIC_CACERT": "foreign-cert", "GOOGLE_APPLICATION_CREDENTIALS": "private-json",
                  "AWS_SHARED_CREDENTIALS_FILE": "foreign-aws", "HTTPS_PROXY": "foreign-proxy"}
        with patch.dict(os.environ, unsafe):
            env = drill.isolated_environment(self.root, self.password, "fake-repository", fake_config())
            self.assertTrue(all(name not in env for name in unsafe))
            self.assertEqual(env["RESTIC_PASSWORD"], self.password)
            self.assertEqual(env["AWS_SECRET_ACCESS_KEY"], "3" * 64)
            self.assertEqual(os.environ["AWS_SESSION_TOKEN"], "foreign-token")

    def test_local_mode_has_no_s3_credentials_and_remote_prefix_is_always_new_fixture_namespace(self):
        env = drill.isolated_environment(self.root, self.password, "local")
        self.assertNotIn("AWS_ACCESS_KEY_ID", env)
        client = drill.Restic(self.binary, self.root, self.password, fake_config(), True)
        self.assertTrue(client.prefix.startswith("fixture-restic-drill/"))
        self.assertTrue(client.repository.endswith("/agroai-backups/" + client.prefix))

    def test_subprocess_secrets_are_child_env_only_and_output_is_captured(self):
        captured = {}
        def execute(command, **kwargs):
            captured.update(command=list(command), env=kwargs["env"].copy(), kwargs=kwargs)
            return subprocess.CompletedProcess(command, 0, stdout=b"{}", stderr=b"private-provider-body")
        client = drill.Restic(self.binary, self.root, self.password, fake_config(), True)
        with patch.object(drill.subprocess, "run", side_effect=execute):
            self.assertEqual(client.run("snapshots", ["snapshots"]), "{}")
        self.assertNotIn(self.password, " ".join(captured["command"]))
        self.assertNotIn("3" * 64, " ".join(captured["command"]))
        self.assertEqual(captured["env"]["RESTIC_PASSWORD"], self.password)
        self.assertTrue(captured["kwargs"]["capture_output"])
        self.assertEqual(captured["kwargs"]["env"], {})  # Cleared after process exit.
        self.assertIn("--no-cache", captured["command"])

    def test_wrong_password_requires_specific_exit_12_not_any_failure(self):
        client = drill.Restic(self.binary, self.root, self.password, fake_config(), True)
        with patch.object(drill.subprocess, "run", return_value=subprocess.CompletedProcess([], 1, b"", b"private-provider-body")):
            with self.assertRaisesRegex(drill.DrillError, "^restic_wrong_password_exit_1$"):
                client.run("wrong_password", ["snapshots"], password="other", expected_exit=12)

    def test_restic_timeout_is_sanitized(self):
        client = drill.Restic(self.binary, self.root, self.password, fake_config(), True)
        with patch.object(drill.subprocess, "run", side_effect=subprocess.TimeoutExpired([], 240, output=b"private-output")):
            with self.assertRaisesRegex(drill.DrillError, "^restic_backup_timeout_remote_state_unconfirmed$"):
                client.run("backup", ["backup", "bundle"])

    def test_existing_work_directory_is_refused_before_any_subprocess(self):
        (self.root / "mine.txt").write_text("retain")
        with patch.object(drill.subprocess, "run") as execute, self.assertRaisesRegex(drill.DrillError, "new_empty_private_directory_required"):
            drill.run_drill(self.root, self.binary, self.password, fake_config())
        execute.assert_not_called()

    def test_unverified_restic_executable_is_refused(self):
        with patch.object(drill.subprocess, "run") as execute, self.assertRaisesRegex(drill.DrillError, "unverified_restic_binary"):
            drill.run_drill(self.root, self.binary, self.password, fake_config())
        execute.assert_not_called()

    def test_complete_orchestration_with_fake_restic_never_uses_prune_or_other_inputs(self):
        snapshot = "a" * 64
        calls = []
        def run(client, step, arguments, **kwargs):
            calls.append((step, arguments, kwargs))
            if step == "init": return json.dumps({"message_type": "initialized"})
            if step == "backup": return json.dumps({"message_type": "summary", "total_files_processed": 4, "snapshot_id": snapshot})
            if step == "snapshots": return json.dumps([{"id": snapshot}])
            if step == "restore":
                (client.root / "downloaded").mkdir()
                shutil.copytree(client.root / "bundle", client.root / "downloaded/bundle")
            return ""
        original_hash = drill.file_hash
        def hash_file(path): return drill.RESTIC_EXE_SHA256 if path == self.binary else original_hash(path)
        with patch.object(drill.Restic, "run", run), patch.object(drill, "file_hash", side_effect=hash_file):
            result = drill.run_drill(self.root, self.binary, self.password, fake_config())
        self.assertTrue(result["ok"], result)
        self.assertFalse(result["production_data_used"] or result["schedule_or_retention_enabled"])
        self.assertEqual([step for step, _, _ in calls], ["preflight", "init", "backup", "snapshots", "check", "wrong_password", "restore"])
        self.assertEqual(calls[0][2]["expected_exit"], 10)
        self.assertEqual(calls[5][2]["expected_exit"], 12)
        self.assertNotIn(self.password, json.dumps(result))
        self.assertNotIn("3" * 64, json.dumps(result))

    @unittest.skipUnless(os.environ.get("AGROAI_TEST_RESTIC"), "opt-in pinned real-restic LOCAL integration")
    def test_real_restic_local_roundtrip_and_wrong_password_rejection(self):
        result = drill.run_drill(self.root, Path(os.environ["AGROAI_TEST_RESTIC"]), self.password, fake_config(), remote=False)
        self.assertTrue(result["ok"], result)
        self.assertEqual(result["backend"], "local-test")
        self.assertTrue(result["wrong_password_rejected"] and result["downloaded_bundle_identical"])


if __name__ == "__main__":
    unittest.main()

"""Stdlib-only synthetic tests. No real credentials or network access."""
from contextlib import redirect_stdout
from datetime import datetime, timezone
import hashlib
import io
import json
import unittest
from unittest.mock import patch

import r2_probe


def config():
    return {"format": "agroai-r2-s3-credentials", "version": 1, "account_id": "1" * 32,
            "bucket": "fixture-backups", "endpoint": "https://" + "1" * 32 + ".r2.cloudflarestorage.com",
            "access_key_id": "2" * 32, "secret_access_key": "3" * 64}


class FakeS3:
    def __init__(self, fault=None):
        self.value = b"foreign" if fault == "exists" else None
        self.calls = []
        self.fault = fault
        self.gets = 0

    def request(self, method, key, body=b"", extra=None):
        self.calls.append((method, key, body, extra))
        if method == "HEAD":
            if self.fault == "denied":
                return 403, b"secret provider response"
            return (200 if self.value is not None else 404), b""
        if method == "PUT":
            if self.fault == "conflict":
                self.value = b"other writer"
                return 412, b"provider body"
            if self.fault == "put_before_send":
                raise TimeoutError("secret transport details")
            if self.value is not None:
                return 412, b""
            self.value = body
            if self.fault == "lost_ack":
                raise TimeoutError("secret transport details")
            return 200, b""
        if method == "GET":
            self.gets += 1
            if self.fault == "get_once" and self.gets == 1:
                raise OSError("secret transport details")
            if self.fault == "redirect":
                return 302, b"redirect to malicious host"
            if self.fault == "mismatch":
                self.value = b"other writer"
            return (200, self.value) if self.value is not None else (404, b"")
        if method == "DELETE":
            if self.fault == "delete_denied":
                return 403, b"secret response"
            self.value = None
            return 204, b""
        raise AssertionError("unexpected_method")


class ProbeTests(unittest.TestCase):
    def run_probe(self, fault=None):
        client = FakeS3(fault)
        result = r2_probe.probe(config(), "a" * 32, client=client)
        self.assertNotIn("secret", json.dumps(result))
        self.assertTrue(all(call[1] == "agroai-access-check/" + "a" * 32 + ".json" for call in client.calls))
        return client, result

    def test_roundtrip_writes_only_one_new_small_object_then_verifies_absence(self):
        client, result = self.run_probe()
        self.assertTrue(result["ok"])
        self.assertEqual([call[0] for call in client.calls], ["HEAD", "PUT", "GET", "DELETE", "HEAD"])
        self.assertLess(result["bytes"], 256)
        self.assertIsNone(client.value)
        self.assertEqual(client.calls[1][3]["if-none-match"], "*")
        self.assertNotIn(config()["secret_access_key"].encode(), client.calls[1][2])

    def test_existing_object_is_never_written_or_deleted(self):
        client, result = self.run_probe("exists")
        self.assertFalse(result["ok"])
        self.assertEqual(result["error"], "head_before_http_200")
        self.assertEqual(len(client.calls), 1)
        self.assertEqual(client.value, b"foreign")

    def test_denied_read_does_not_attempt_put(self):
        client, result = self.run_probe("denied")
        self.assertEqual(result["error"], "head_before_http_403")
        self.assertEqual(len(client.calls), 1)

    def test_atomic_put_conflict_never_deletes_other_writers_object(self):
        client, result = self.run_probe("conflict")
        self.assertEqual(result["error"], "put_http_412")
        self.assertEqual([call[0] for call in client.calls], ["HEAD", "PUT"])
        self.assertEqual(client.value, b"other writer")

    def test_lost_put_acknowledgement_reconciles_and_cleans_only_own_payload(self):
        client, result = self.run_probe("lost_ack")
        self.assertFalse(result["ok"])
        self.assertEqual(result["error"], "network_or_transport_failure")
        self.assertTrue(result["deleted"] and result["absence_verified"])
        self.assertIsNone(client.value)

    def test_failed_put_before_commit_needs_no_delete(self):
        client, result = self.run_probe("put_before_send")
        self.assertTrue(result["absence_verified"])
        self.assertFalse(result["deleted"])
        self.assertNotIn("DELETE", [call[0] for call in client.calls])

    def test_failed_read_still_cleans_confirmed_own_object(self):
        client, result = self.run_probe("get_once")
        self.assertFalse(result["ok"])
        self.assertTrue(result["deleted"] and result["absence_verified"])
        self.assertIsNone(client.value)

    def test_changed_payload_is_not_deleted_and_cleanup_is_not_claimed(self):
        client, result = self.run_probe("mismatch")
        self.assertEqual(result["error"], "read_content_mismatch")
        self.assertEqual(result["cleanup_error"], "cleanup_ownership_unconfirmed")
        self.assertFalse(result["deleted"] or result["absence_verified"])
        self.assertNotIn("DELETE", [call[0] for call in client.calls])

    def test_delete_denial_is_an_explicit_failure_not_false_success(self):
        _, result = self.run_probe("delete_denied")
        self.assertFalse(result["ok"] or result["absence_verified"])
        self.assertEqual(result["cleanup_error"], "cleanup_delete_http_403")

    def test_redirect_is_failure_not_credential_forwarding(self):
        client, result = self.run_probe("redirect")
        self.assertEqual(result["error"], "get_http_302")
        self.assertNotIn("DELETE", [call[0] for call in client.calls])

    def test_configuration_and_exact_bucket_are_checked_before_network(self):
        self.assertEqual(r2_probe.configuration(json.dumps(config()), "fixture-backups"), config())
        for field, value in (("endpoint", "http://example.com"), ("endpoint", "https://example.com"),
                             ("endpoint", config()["endpoint"] + "/unexpected"),
                             ("endpoint", config()["endpoint"] + "?credential=x"),
                             ("bucket", "model-bucket"), ("version", True), ("secret_access_key", "bad")):
            with self.subTest(field=field, value=value), self.assertRaises((r2_probe.ProbeError, ValueError)):
                r2_probe.configuration(json.dumps({**config(), field: value}), "fixture-backups")

    def test_duplicate_configuration_fields_are_rejected(self):
        with self.assertRaises(r2_probe.ProbeError):
            r2_probe.configuration(json.dumps(config()).replace('"version": 1', '"version": 1, "version": 1'), "fixture-backups")

    def test_malformed_probe_id_is_rejected_before_any_request(self):
        for value in ("../foreign", "a" * 31, "a" * 33, "A" * 32):
            client = FakeS3()
            with self.assertRaises(r2_probe.ProbeError):
                r2_probe.probe(config(), value, client=client)
            self.assertEqual(client.calls, [])

    def test_sigv4_is_payload_path_method_and_conditional_header_bound(self):
        kwargs = dict(host="example.com", access_key="fake-access", secret_key="fake-secret",
                      now=datetime(2026, 1, 1, tzinfo=timezone.utc))
        headers = r2_probe.signed_headers("PUT", "/bucket/object", b"test", extra={"if-none-match": "*"}, **kwargs)
        self.assertEqual(headers["x-amz-date"], "20260101T000000Z")
        self.assertEqual(headers["x-amz-content-sha256"], hashlib.sha256(b"test").hexdigest())
        self.assertIn("/20260101/auto/s3/aws4_request", headers["authorization"])
        self.assertIn("SignedHeaders=host;if-none-match;x-amz-content-sha256;x-amz-date", headers["authorization"])
        for method, path, body, extra in (("GET", "/bucket/object", b"test", {"if-none-match": "*"}),
                                          ("PUT", "/bucket/other", b"test", {"if-none-match": "*"}),
                                          ("PUT", "/bucket/object", b"changed", {"if-none-match": "*"}),
                                          ("PUT", "/bucket/object", b"test", {})):
            self.assertNotEqual(headers["authorization"], r2_probe.signed_headers(method, path, body, extra=extra, **kwargs)["authorization"])

    def test_transport_uses_verified_tls_bounded_response_and_no_redirect_handler(self):
        class Response:
            status = 302
            def read(self, size):
                self.size = size
                return b"redirection"
        response = Response()
        with patch.object(r2_probe.http.client, "HTTPSConnection") as factory:
            connection = factory.return_value
            connection.getresponse.return_value = response
            result = r2_probe.S3(config()).request("GET", "agroai-access-check/" + "a" * 32 + ".json")
            self.assertEqual(result[0], 302)
            self.assertEqual(factory.call_count, 1)
            self.assertEqual(factory.call_args.kwargs["timeout"], 20)
            self.assertEqual(factory.call_args.kwargs["context"].verify_mode, r2_probe.ssl.CERT_REQUIRED)
            self.assertEqual(response.size, 4097)
            connection.close.assert_called_once()

    def test_cli_invalid_input_reports_no_raw_values(self):
        output = io.StringIO()
        with patch.object(r2_probe.sys, "stdin", io.StringIO('not-json-secret-value')), redirect_stdout(output):
            code = r2_probe.main(["--probe-id", "a" * 32])
        self.assertEqual(code, 1)
        self.assertNotIn("not-json-secret-value", output.getvalue())
        self.assertEqual(json.loads(output.getvalue()), {"ok": False, "error": "invalid_configuration_or_local_failure"})


if __name__ == "__main__":
    unittest.main()

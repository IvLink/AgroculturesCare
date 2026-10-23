"""One-object R2 S3 access probe. Credentials arrive ONLY through private stdin.

No dependencies, redirects, cloud listing, database access, retries of PUT, or raw errors.
This is not a backup uploader/restic implementation.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import hmac
import http.client
import json
import re
import secrets
import ssl
import sys
from urllib.parse import urlsplit


class ProbeError(Exception):
    pass


def require(condition, code):
    if not condition:
        raise ProbeError(code)


def configuration(text, expected_bucket):
    def unique(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result, "invalid_configuration")
            result[key] = value
        return result
    data = json.loads(text, object_pairs_hook=unique)
    require(type(data) is dict and set(data) == {
        "format", "version", "account_id", "bucket", "endpoint", "access_key_id", "secret_access_key"
    }, "invalid_configuration")
    require(data["format"] == "agroai-r2-s3-credentials" and type(data["version"]) is int
            and data["version"] == 1, "invalid_configuration")
    for field, size in (("account_id", 32), ("access_key_id", 32), ("secret_access_key", 64)):
        require(type(data[field]) is str and re.fullmatch(r"[0-9a-f]{%d}" % size, data[field]), "invalid_configuration")
    require(type(expected_bucket) is str and re.fullmatch(r"[a-z0-9][a-z0-9-]{1,61}[a-z0-9]", expected_bucket)
            and data["bucket"] == expected_bucket, "unexpected_bucket")
    require(type(data["endpoint"]) is str, "invalid_endpoint")
    uri = urlsplit(data["endpoint"])
    account = data["account_id"]
    hosts = {account + middle + ".r2.cloudflarestorage.com" for middle in ("", ".eu", ".us", ".fedramp")}
    require(uri.scheme == "https" and uri.hostname in hosts and uri.port in (None, 443)
            and uri.username is None and uri.password is None and not uri.query and not uri.fragment
            and uri.path in ("", "/") and data["endpoint"] == data["endpoint"].strip(), "invalid_endpoint")
    return data


def signed_headers(method, path, body, *, host, access_key, secret_key, extra=None, now=None, region="auto"):
    now = now or datetime.now(timezone.utc)
    stamp = now.strftime("%Y%m%dT%H%M%SZ")
    day = stamp[:8]
    digest = hashlib.sha256(body).hexdigest()
    headers = {"host": host, "x-amz-content-sha256": digest, "x-amz-date": stamp, **(extra or {})}
    names = ";".join(sorted(headers))
    canonical_headers = "".join(f"{name}:{headers[name]}\n" for name in sorted(headers))
    canonical = f"{method}\n{path}\n\n{canonical_headers}\n{names}\n{digest}"
    scope = f"{day}/{region}/s3/aws4_request"
    to_sign = f"AWS4-HMAC-SHA256\n{stamp}\n{scope}\n{hashlib.sha256(canonical.encode()).hexdigest()}"
    key = ("AWS4" + secret_key).encode()
    for value in (day, region, "s3", "aws4_request"):
        key = hmac.new(key, value.encode(), hashlib.sha256).digest()
    signature = hmac.new(key, to_sign.encode(), hashlib.sha256).hexdigest()
    headers["authorization"] = f"AWS4-HMAC-SHA256 Credential={access_key}/{scope}, SignedHeaders={names}, Signature={signature}"
    return headers


class S3:
    def __init__(self, config):
        self.config = config
        self.host = urlsplit(config["endpoint"]).hostname

    def request(self, method, key, body=b"", extra=None):
        # Both bucket and key are restricted ASCII; no general URL/URI signing is offered here.
        require(re.fullmatch(r"agroai-access-check/[0-9a-f]{32}\.json", key), "invalid_object_key")
        require(method in ("HEAD", "PUT", "GET", "DELETE"), "invalid_method")
        path = f"/{self.config['bucket']}/{key}"
        headers = signed_headers(method, path, body, host=self.host, access_key=self.config["access_key_id"],
                                 secret_key=self.config["secret_access_key"], extra=extra)
        connection = http.client.HTTPSConnection(self.host, timeout=20, context=ssl.create_default_context())
        try:
            connection.request(method, path, body=body, headers=headers)
            response = connection.getresponse()
            payload = response.read(4097)
            require(len(payload) <= 4096, "response_too_large")
            # http.client never follows Location redirects. No provider body/headers are logged.
            return response.status, payload
        finally:
            connection.close()


def probe(config, probe_id, *, client=None):
    require(bool(re.fullmatch(r"[0-9a-f]{32}", probe_id)), "invalid_probe_id")
    key = f"agroai-access-check/{probe_id}.json"
    payload = json.dumps({"purpose": "agroai-r2-access-check", "probe_id": probe_id,
                          "nonce": secrets.token_hex(32)}, separators=(",", ":")).encode()
    client = client or S3(config)
    result = {"ok": False, "bucket": config["bucket"], "object_key": key, "bytes": len(payload),
              "written": False, "read_verified": False, "deleted": False, "absence_verified": False,
              "error": None, "cleanup_error": None}
    maybe_written = False
    try:
        status, _ = client.request("HEAD", key)
        require(status == 404, f"head_before_http_{status}")
        maybe_written = True  # Even a lost response may mean PUT committed: reconcile in finally.
        status, _ = client.request("PUT", key, payload,
                                   {"if-none-match": "*", "content-type": "application/json", "cache-control": "no-store"})
        if 400 <= status < 500:
            maybe_written = False  # Explicit failure/conditional conflict: never delete another writer's object.
        require(status in (200, 201), f"put_http_{status}")
        result["written"] = True
        status, received = client.request("GET", key)
        require(status == 200, f"get_http_{status}")
        require(hmac.compare_digest(received, payload), "read_content_mismatch")
        result["read_verified"] = True
        status, _ = client.request("DELETE", key)
        require(status in (200, 204), f"delete_http_{status}")
        result["deleted"] = True
        status, _ = client.request("HEAD", key)
        require(status == 404, f"head_after_http_{status}")
        result["absence_verified"] = True
    except Exception as error:
        result["error"] = str(error) if isinstance(error, ProbeError) else "network_or_transport_failure"
    finally:
        if maybe_written and not result["absence_verified"]:
            try:
                status, received = client.request("GET", key)
                if status == 404:
                    result["absence_verified"] = True
                else:
                    require(status == 200 and hmac.compare_digest(received, payload), "cleanup_ownership_unconfirmed")
                    status, _ = client.request("DELETE", key)
                    require(status in (200, 204), f"cleanup_delete_http_{status}")
                    result["deleted"] = True
                    status, _ = client.request("HEAD", key)
                    require(status == 404, f"cleanup_head_http_{status}")
                    result["absence_verified"] = True
            except Exception as error:
                result["cleanup_error"] = str(error) if isinstance(error, ProbeError) else "cleanup_transport_failure"
    result["ok"] = all(result[name] for name in ("written", "read_verified", "deleted", "absence_verified")) and result["error"] is None
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--probe-id", required=True)
    parser.add_argument("--expected-bucket", default="agroai-backups")
    args = parser.parse_args(argv)
    try:
        text = sys.stdin.read(16385)
        require(len(text) <= 16384, "invalid_configuration")
        config = configuration(text, args.expected_bucket)
        result = probe(config, args.probe_id)
    except Exception:
        result = {"ok": False, "error": "invalid_configuration_or_local_failure"}
    print(json.dumps(result, separators=(",", ":")))
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())

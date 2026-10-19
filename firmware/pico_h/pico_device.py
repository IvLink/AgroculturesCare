"""Bounded USB NDJSON request/response protocol, shared with host-side contract tests."""
import json

MAX_REQUEST_BYTES = 256


def request_id_from(line):
    if len(line) > MAX_REQUEST_BYTES:
        return None
    try:
        request = json.loads(line)
    except (ValueError, UnicodeError):
        return None
    if not isinstance(request, dict) or set(request) != {"protocol", "version", "type", "request_id"}:
        return None
    nonce = request["request_id"]
    if (request["protocol"] != "agro-pico" or type(request["version"]) is not int
            or request["version"] != 1 or request["type"] != "read"
            or not isinstance(nonce, str) or len(nonce) != 32
            or any(c not in "0123456789abcdef" for c in nonce)):
        return None
    return nonce


class Device:
    def __init__(self, board_id, boot_id, sensors, ticks_ms):
        self.board_id, self.boot_id = board_id, boot_id
        self.sensors, self.ticks_ms = sensors, ticks_ms
        self.sequence = 0

    def reply(self, line):
        nonce = request_id_from(line)
        if nonce is None:
            return None
        # Sample AFTER receiving this challenge. No autonomous telemetry queue or old sample cache.
        readings = self.sensors.sample()
        result = {"protocol": "agro-pico", "version": 1, "type": "sample", "firmware": "0.2.0",
                  "request_id": nonce, "board_id": self.board_id, "boot_id": self.boot_id,
                  "sequence": self.sequence, "ticks_ms": self.ticks_ms(), "readings": readings}
        self.sequence += 1
        return json.dumps(result) + "\n"


class RequestBuffer:
    def __init__(self):
        self.buffer, self.discard = "", False

    def feed(self, character):
        if character == "\n":
            line = None if self.discard else self.buffer.rstrip("\r")
            self.buffer, self.discard = "", False
            return line
        if not self.discard:
            if len(self.buffer) >= MAX_REQUEST_BYTES:
                self.buffer, self.discard = "", True
            else:
                self.buffer += character
        return None

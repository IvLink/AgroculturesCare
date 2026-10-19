"""Strict v1 wire validation. A syntactically valid transcript alone is not live evidence."""
import json
import math
import re
from dataclasses import dataclass

MAX_FRAME_BYTES = 2048
NONCE = re.compile(r"[0-9a-f]{32}\Z")
BOARD = re.compile(r"(?:[0-9a-f]{2}){8,16}\Z")
RANGES = {"air_temperature": ("celsius", -40, 125), "air_humidity": ("percent", 0, 100),
          "soil_temperature": ("celsius", -55, 125), "soil_moisture": ("percent", 0, 100)}


class ProtocolError(ValueError):
    pass


def require(condition, reason):
    if not condition:
        raise ProtocolError(reason)


def integer(value, low, high):
    return type(value) is int and low <= value <= high


def finite(value, low, high):
    return type(value) in (int, float) and low <= value <= high and math.isfinite(value)


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "duplicate_key")
        result[key] = value
    return result


def invalid_constant(value):
    raise ProtocolError("non_finite_json")


def load_json(line):
    require(len(line) <= MAX_FRAME_BYTES, "oversize")
    try:
        return json.loads(line, object_pairs_hook=unique_object, parse_constant=invalid_constant)
    except (ValueError, UnicodeError, RecursionError):
        raise ProtocolError("invalid_json") from None


@dataclass(frozen=True)
class Sample:
    board_id: str
    boot_id: str
    sequence: int
    payload: str  # Canonical immutable bytes-as-text, not a mutable caller-owned dictionary.


def parse_sample(line: bytes, request_id: str, board_id: str) -> Sample:
    data = load_json(line)
    require(type(data) is dict and set(data) == {"protocol", "version", "type", "firmware", "request_id",
            "board_id", "boot_id", "sequence", "ticks_ms", "readings"}, "envelope")
    require(data["protocol"] == "agro-pico" and type(data["version"]) is int and data["version"] == 1
            and data["type"] == "sample", "version_or_type")
    require(isinstance(request_id, str) and bool(NONCE.fullmatch(request_id)) and data["request_id"] == request_id, "request_id")
    require(isinstance(board_id, str) and bool(BOARD.fullmatch(board_id)) and data["board_id"] == board_id, "board_id")
    require(isinstance(data["boot_id"], str) and bool(NONCE.fullmatch(data["boot_id"])), "boot_id")
    require(integer(data["sequence"], 0, 2**31 - 1) and integer(data["ticks_ms"], 0, 2**32 - 1), "counter")
    require(isinstance(data["firmware"], str) and bool(re.fullmatch(r"[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}", data["firmware"])), "firmware")
    readings = data["readings"]
    require(type(readings) is dict and set(readings) == set(RANGES), "metrics")
    for metric, (unit, low, high) in RANGES.items():
        item = readings[metric]
        soil = metric == "soil_moisture"
        keys = {"unit", "status", "value"} | ({"raw", "dry_raw", "wet_raw"} if soil else set())
        require(type(item) is dict and set(item) == keys and item["unit"] == unit, "reading_shape")
        status = item["status"]
        require(status in ("ok", "error") or (soil and status == "uncalibrated"), "status")
        require(finite(item["value"], low, high) if status == "ok" else item["value"] is None, "value")
        if soil:
            raw, dry, wet = item["raw"], item["dry_raw"], item["wet_raw"]
            if status == "ok":
                require(integer(raw, 1, 65534) and integer(dry, 0, 65535) and integer(wet, 0, 65535)
                        and abs(dry - wet) >= 1000, "calibration")
                expected = max(0, min(100, 100 * (raw - dry) / (wet - dry)))
                require(abs(item["value"] - expected) <= 0.011, "calibration_value")
            else:
                require(dry is None and wet is None and (raw is None or integer(raw, 0, 65535)), "raw")
                if status == "uncalibrated":
                    require(integer(raw, 1, 65534), "uncalibrated_raw")
    return Sample(board_id, data["boot_id"], data["sequence"], json.dumps(data, sort_keys=True, separators=(",", ":"), allow_nan=False))


class LineBuffer:
    """Discard a whole oversize line, not just its prefix; accept partial/CRLF USB chunks."""
    def __init__(self):
        self.buffer = bytearray()
        self.discard = False

    def feed(self, chunk: bytes):
        lines = []
        for byte in chunk:
            if byte == 10:
                if not self.discard:
                    lines.append(bytes(self.buffer).rstrip(b"\r"))
                self.buffer.clear()
                self.discard = False
            elif not self.discard:
                if len(self.buffer) >= MAX_FRAME_BYTES:
                    self.buffer.clear()
                    self.discard = True
                else:
                    self.buffer.append(byte)
        return lines

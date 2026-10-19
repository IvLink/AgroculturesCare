import json
import secrets
import time
from dataclasses import dataclass
from datetime import datetime, timezone
from .protocol import LineBuffer, ProtocolError, Sample, parse_sample, require


@dataclass(frozen=True)
class Exchange:
    sample: Sample
    requested_at: datetime
    received_at: datetime
    roundtrip_ms: float


def utc_now():
    return datetime.now(timezone.utc)


def aware(value):
    require(value.tzinfo is not None and value.utcoffset() is not None, "host_clock_naive")
    return value.astimezone(timezone.utc)


def read_sample(port, board_id, timeout=3.0, *, monotonic=time.monotonic, clock=utc_now,
                nonce_factory=lambda: secrets.token_hex(16)):
    require(0 < timeout <= 3.0, "timeout_range")
    port.reset_input_buffer()
    request_id = nonce_factory()
    request = (json.dumps({"protocol": "agro-pico", "version": 1, "type": "read", "request_id": request_id}) + "\n").encode()
    started_at, started = aware(clock()), monotonic()
    if port.write(request) != len(request):
        raise OSError("incomplete_serial_write")
    buffer, size = LineBuffer(), 0
    while monotonic() - started < timeout:
        chunk = port.read(256)  # Serial read timeout MUST be <= 0.2 s, not an unbounded readline.
        size += len(chunk)
        require(size <= 65536, "serial_noise_budget")
        for line in buffer.feed(chunk):
            try:
                sample = parse_sample(line, request_id, board_id)
            except ProtocolError:
                continue  # Boot/REPL noise and old replies do not extend this request's deadline.
            elapsed, received_at = monotonic() - started, aware(clock())
            require(0 <= elapsed <= timeout, "late_response")
            require(received_at >= started_at, "host_clock_backwards")
            require(abs((received_at - started_at).total_seconds() - elapsed) <= 0.5, "host_clock_jump")
            return Exchange(sample, started_at, received_at, elapsed * 1000)
    raise TimeoutError("no_fresh_pico_reply")

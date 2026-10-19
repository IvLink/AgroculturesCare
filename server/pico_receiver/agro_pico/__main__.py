import argparse
import json
import logging
import os
import time
from pathlib import Path
from .protocol import BOARD, MAX_FRAME_BYTES, ProtocolError, load_json, parse_sample, require
from .store import PicoStore
from .transport import read_sample


def check_fixture(path, board_id):
    count = 0
    with path.open("rb") as file:
        while line := file.readline(MAX_FRAME_BYTES + 2):
            data = load_json(line.rstrip(b"\r\n"))
            require(type(data) is dict, "fixture_envelope")
            parse_sample(line.rstrip(b"\r\n"), data.get("request_id", ""), board_id)
            count += 1
    if not count:
        raise ValueError("empty_fixture")
    print(json.dumps({"source": "fixture", "validated": count, "database_writes": 0, "freshness_verified": False}))


def main(argv=None):
    parser = argparse.ArgumentParser(description="Pico USB acquisition staging, NOT the live site API")
    parser.add_argument("--port", help="Explicit COM port or /dev/serial/by-id/...; no auto-discovery")
    parser.add_argument("--board-id", required=True, help="machine.unique_id().hex() from your Pico")
    parser.add_argument("--db", type=Path)
    parser.add_argument("--once", action="store_true")
    parser.add_argument("--check-fixture", type=Path, help="Validate a test transcript; never open serial or write SQLite")
    args = parser.parse_args(argv)
    if not BOARD.fullmatch(args.board_id):
        parser.error("--board-id must be 8..16 bytes of lowercase hex")
    if args.check_fixture:
        if args.port or args.db or args.once:
            parser.error("fixture checking cannot use --port, --db or --once")
        check_fixture(args.check_fixture, args.board_id)
        return 0
    if not args.port:
        parser.error("--port is required for hardware; there is no fixture fallback")
    import serial  # Optional dependency; checking fixtures uses only Python's standard library.
    store = PicoStore(args.db or Path(__file__).parents[1] / "data" / "pico.sqlite3", mode="hardware")
    while True:
        try:
            options = {} if os.name == "nt" else {"exclusive": True}
            with serial.Serial(args.port, 115200, timeout=0.2, write_timeout=2, **options) as port:
                while True:
                    started = time.monotonic()
                    try:
                        exchange = read_sample(port, args.board_id)
                        accepted = store.save(exchange)
                        print(json.dumps({"source": "hardware", "accepted": accepted, "board_id": args.board_id,
                            "sequence": exchange.sample.sequence, "received_at": exchange.received_at.isoformat()}), flush=True)
                    except (ProtocolError, TimeoutError) as error:
                        logging.warning("Pico sample rejected (%s); last acquisition is unchanged", type(error).__name__)
                        if args.once:
                            return 1
                    if args.once:
                        return 0
                    time.sleep(max(0, 5 - (time.monotonic() - started)))
        except (serial.SerialException, OSError) as error:
            logging.warning("Pico disconnected (%s); no sample is manufactured", type(error).__name__)
            if args.once:
                return 1
            time.sleep(2)


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO)
    try:
        raise SystemExit(main())
    except KeyboardInterrupt:
        raise SystemExit(130)

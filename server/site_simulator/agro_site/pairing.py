"""Generate a short-lived one-use code locally; no unauthenticated code-issuing HTTP API."""
import argparse
import os
from datetime import datetime, timezone
from pathlib import Path
from .store import TelemetryStore
from .access_store import SiteAccessStore


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--zone", default="zone-1")
    parser.add_argument("--db", type=Path, default=Path(os.environ.get("SITE_API_DB") or os.environ.get("SITE_SIMULATOR_DB") or Path(__file__).parents[1] / "data" / "telemetry.sqlite3"))
    args = parser.parse_args()
    code = SiteAccessStore(TelemetryStore.for_operator(args.db.resolve())).create_code(args.zone, datetime.now(timezone.utc))
    print(f"Site access code for {args.zone} (one use, expires in 5 minutes): {code}")


if __name__ == "__main__":
    main()

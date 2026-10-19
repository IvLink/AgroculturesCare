"""Local-only operator CLI. Never exposes an admin credential or scenario-write endpoint."""
import argparse
import os
from datetime import datetime, timezone
from pathlib import Path
from .store import TelemetryStore
from .access_store import SiteAccessStore
from .models import Scenario


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--db", type=Path, default=Path(os.environ.get("SITE_API_DB") or os.environ.get("SITE_SIMULATOR_DB") or Path(__file__).parents[1] / "data" / "telemetry.sqlite3"))
    commands = parser.add_subparsers(dest="command", required=True)
    code = commands.add_parser("code")
    code.add_argument("--zone", default="zone-1")
    commands.add_parser("devices")
    revoke = commands.add_parser("revoke")
    revoke.add_argument("installation_id")
    scenario = commands.add_parser("scenario")
    scenario.add_argument("name", choices=[item.value for item in Scenario])
    args = parser.parse_args()
    store = TelemetryStore.for_operator(args.db.resolve())
    access = SiteAccessStore(store)
    if args.command == "code":
        print("One-use site access code (expires in 5 minutes):", access.create_code(args.zone, datetime.now(timezone.utc)))
    elif args.command == "devices":
        for device in access.devices():
            print(*device)
    elif args.command == "revoke":
        access.revoke(args.installation_id)
        print("Device access revoked; pending push disabled")
    elif args.command == "scenario":
        store.set_scenario(Scenario(args.name))
        print("Scenario selected; worker will sample on its next cycle:", args.name)


if __name__ == "__main__":
    main()

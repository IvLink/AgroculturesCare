import json
import logging
import sqlite3
from .models import Reading


class DeviceSource:
    def __init__(self, database, board_id, source):
        from agro_pico.archive import PicoArchive
        self.archive=PicoArchive(database,mode="hardware" if source=="device" else "fixture",board_id=board_id)
        self.board_id,self.source=board_id,source
        self.device_id=f"pico-{board_id}" if source=="device" else f"pico-fixture-{board_id}"
        self.failed=False

    def sync(self, store, now):
        try:
            batch=self.archive.batch(store.device_cursor())
            frames=[]
            for frame in batch:
                exchange=frame.exchange
                values=json.loads(exchange.sample.payload)["readings"]
                readings=[Reading(sensor_id=f"{self.device_id}-{metric}",device_id=self.device_id,
                    metric=metric,unit=value["unit"],value=value["value"],measured_at=exchange.received_at,
                    quality={"ok":"current","error":"error","uncalibrated":"uncalibrated"}[value["status"]],
                    raw=value.get("raw"),dry_raw=value.get("dry_raw"),wet_raw=value.get("wet_raw"))
                    for metric,value in values.items()]
                frames.append((frame.cursor,exchange.received_at,readings))
            store.ingest_device(frames,now,check_connection=len(batch)<500)
            self.failed=False
        except (sqlite3.Error,ValueError,KeyError,TypeError) as error:
            self.failed=True
            logging.getLogger(__name__).warning("Pico import unavailable (%s); retained readings unchanged",type(error).__name__)
            # Failed frames never commit; the host watchdog can still observe an aging receipt.
            try:
                store.ingest_device([],now,unavailable=True)
            except (sqlite3.Error,ValueError):
                logging.getLogger(__name__).warning("Device watchdog storage unavailable")

    def waiting(self):
        return [Reading(sensor_id=f"{self.device_id}-{metric}",device_id=self.device_id,metric=metric,
            unit="celsius" if "temperature" in metric else "percent",value=None,measured_at=None,quality="waiting")
            for metric in ("air_temperature","air_humidity","soil_temperature","soil_moisture")]

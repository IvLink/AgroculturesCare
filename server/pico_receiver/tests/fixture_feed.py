"""Explicit software-only bench feeder. Can write ONLY a fixture-owned acquisition database."""
import argparse
import json
import sys
import time
from datetime import datetime,timedelta,timezone
from pathlib import Path
from uuid import uuid4
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from agro_pico.protocol import parse_sample
from agro_pico.store import PicoStore
from agro_pico.transport import Exchange


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--db',type=Path,required=True)
    parser.add_argument('--control',type=Path,required=True,help='JSON {"mode":"uncalibrated|calibrated|sensor_error|paused"}')
    args=parser.parse_args()
    store=PicoStore(args.db,mode='fixture')
    template=json.loads((Path(__file__).parents[1]/'fixtures/uncalibrated-v1.jsonl').read_text())
    boot,sequence=uuid4().hex,0
    print('FIXTURE ONLY: no physical USB, no production history or FCM.',flush=True)
    while True:
        mode=json.loads(args.control.read_text())['mode']
        if mode not in ('uncalibrated','calibrated','sensor_error','paused'):
            raise ValueError('Unknown explicit fixture mode')
        if mode!='paused':
            data=json.loads(json.dumps(template))
            data.update(boot_id=boot,sequence=sequence,request_id=uuid4().hex,ticks_ms=int(time.monotonic()*1000)%(2**30))
            if mode=='calibrated':
                data['readings']['soil_moisture'].update(status='ok',value=50,raw=35000,dry_raw=50000,wet_raw=20000)
            elif mode=='sensor_error':
                data['readings']['air_temperature'].update(status='error',value=None)
            at=datetime.now(timezone.utc)
            sample=parse_sample(json.dumps(data).encode(),data['request_id'],data['board_id'])
            store.save(Exchange(sample,at-timedelta(seconds=1),at,1000))
            sequence+=1
        time.sleep(5)


if __name__=='__main__':
    try: main()
    except KeyboardInterrupt: raise SystemExit(130)

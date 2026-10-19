import json
import pytest
from conftest import BOARD, NONCE
from agro_pico.protocol import LineBuffer, MAX_FRAME_BYTES, ProtocolError, parse_sample


def decode(payload):
    return parse_sample(json.dumps(payload).encode(),NONCE,BOARD)


@pytest.mark.parametrize("field,value", [("version",2),("version",True),("type","read"),
    ("protocol","other"),("request_id","b"*32),("board_id","f"*16),("boot_id","bad"),
    ("sequence",True),("sequence",-1),("sequence",1.0),("ticks_ms",-1),("firmware","latest")])
def test_wrong_envelope_is_rejected(payload, field, value):
    payload[field] = value
    with pytest.raises(ProtocolError):
        decode(payload)


@pytest.mark.parametrize("mutation", ["extra","missing","unit","unknown_metric","status","bool","nan","huge","error_value","uncal_value","fake_percent","missing_raw"])
def test_invalid_sensor_payload_never_crosses_protocol_boundary(payload, mutation):
    values = payload["readings"]
    item = values["air_temperature"]
    if mutation == "extra": payload["timestamp"] = "invented"
    elif mutation == "missing": del values["air_humidity"]
    elif mutation == "unit": item["unit"] = "fahrenheit"
    elif mutation == "unknown_metric": values["relay"] = item
    elif mutation == "status": item["status"] = "stale"
    elif mutation == "bool": item["value"] = True
    elif mutation == "nan": item["value"] = float("nan")
    elif mutation == "huge": item["value"] = 10**1000
    elif mutation == "error_value": item["status"] = "error"
    elif mutation == "uncal_value": values["soil_moisture"]["value"] = 50
    elif mutation == "fake_percent": values["soil_moisture"].update(status="ok",value=10,dry_raw=50000,wet_raw=20000)
    elif mutation == "missing_raw": values["soil_moisture"]["raw"] = None
    with pytest.raises(ProtocolError):
        decode(payload)


def test_duplicate_keys_invalid_utf8_and_non_json_are_rejected(payload):
    body=json.dumps(payload).encode()
    for line in (body.replace(b'"version": 1',b'"version": 2,"version": 1'),b'\xff',b'[]',b'null',b'boot',b' '*2049):
        with pytest.raises(ProtocolError):
            parse_sample(line,NONCE,BOARD)


def test_zero_negative_temperature_and_error_null_are_distinct(payload):
    payload["readings"]["air_temperature"]["value"] = 0
    payload["readings"]["soil_temperature"]["value"] = -20.25
    payload["readings"]["air_humidity"].update(status="error",value=None)
    mapped=json.loads(decode(payload).payload)["readings"]
    assert mapped["air_temperature"]["value"] == 0
    assert mapped["soil_temperature"]["value"] == -20.25
    assert mapped["air_humidity"] == {"unit":"percent","status":"error","value":None}


def test_fragmentation_crlf_oversize_and_invalid_suffix_do_not_create_partial_frames(payload):
    body=json.dumps(payload).encode()
    buffer=LineBuffer()
    stream=b'x'*(MAX_FRAME_BYTES+1)+body+b'\n'+body+b'\r\n'
    lines=[]
    for byte in stream:
        lines.extend(buffer.feed(bytes([byte])))
        assert len(buffer.buffer) <= MAX_FRAME_BYTES
    assert lines == [body]
    assert parse_sample(lines[0],NONCE,BOARD).sequence == 0

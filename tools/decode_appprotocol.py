#!/usr/bin/env python3
"""Decode a Spotify head-unit (app protocol) session from a btsnoop log.

Uses tshark for HCI/L2CAP/RFCOMM reassembly, then decodes framing B
(0x7E ... 0x7C, escaped, CRC-16) and the MessagePack WAMP messages.

Usage: decode_appprotocol.py <btsnoop.log> [--channel N] [--acks] [--full]
"""
import argparse
import json
import subprocess
import sys

import msgpack

WAMP = {1: "HELLO", 2: "WELCOME", 3: "ABORT", 4: "CHALLENGE", 5: "AUTHENTICATE",
        6: "GOODBYE", 8: "ERROR", 16: "PUBLISH", 17: "PUBLISHED", 32: "SUBSCRIBE",
        33: "SUBSCRIBED", 34: "UNSUBSCRIBE", 35: "UNSUBSCRIBED", 36: "EVENT",
        48: "CALL", 50: "RESULT", 64: "REGISTER", 65: "REGISTERED", 68: "INVOCATION",
        70: "YIELD"}


def crc16(data: bytes) -> int:
    crc = 0xFFFF
    for b in data:
        crc = ((crc << 8) | (crc >> 8)) & 0xFFFF
        crc ^= b
        crc ^= (crc & 0xFF) >> 4
        crc ^= (crc << 12) & 0xFFFF
        crc ^= ((crc & 0xFF) << 5) & 0xFFFF
    return crc


class Deframer:
    """Framing B: 0x7E type seq escaped(len32 payload crc16) 0x7C."""

    def __init__(self):
        self.buf = bytearray()

    def feed(self, data: bytes):
        self.buf += data
        while True:
            start = self.buf.find(0x7E)
            if start < 0:
                self.buf.clear()
                return
            end = self.buf.find(0x7C, start + 1)
            if end < 0:
                del self.buf[:start]
                return
            raw = bytes(self.buf[start + 1:end])
            del self.buf[:end + 1]
            yield self._parse(raw)

    @staticmethod
    def _parse(raw: bytes):
        out = bytearray()
        it = iter(raw)
        for b in it:
            if b == 0x7D:
                b = (next(it) + 0x20) & 0xFF
            out.append(b)
        ftype, seq = out[0], out[1]
        length = int.from_bytes(out[2:6], "big")
        payload = bytes(out[6:6 + length])
        crc_rx = int.from_bytes(out[6 + length:8 + length], "big")
        crc_ok = crc16(bytes(out[:6 + length])) == crc_rx
        return ftype, seq, payload, crc_ok


def to_jsonable(o, full):
    if isinstance(o, bytes):
        return f"<{len(o)} bytes>" if not full or len(o) > 64 else o.hex()
    if isinstance(o, dict):
        return {str(k): to_jsonable(v, full) for k, v in o.items()}
    if isinstance(o, (list, tuple)):
        return [to_jsonable(v, full) for v in o]
    if isinstance(o, str) and not full and len(o) > 200:
        return o[:200] + "…"
    return o


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("log")
    ap.add_argument("--channel", type=int, default=None, help="RFCOMM server channel")
    ap.add_argument("--acks", action="store_true", help="also print ACK frames")
    ap.add_argument("--full", action="store_true", help="don't truncate long values")
    args = ap.parse_args()

    flt = "data && btrfcomm"
    if args.channel is not None:
        flt += f" && btrfcomm.channel=={args.channel}"
    rows = subprocess.run(
        ["tshark", "-r", args.log, "-Y", flt, "-T", "fields",
         "-e", "frame.number", "-e", "frame.time_relative", "-e", "hci_h4.direction", "-e", "data.data"],
        capture_output=True, text=True, check=True).stdout.splitlines()

    deframers = {"0x00": Deframer(), "0x01": Deframer()}
    for row in rows:
        fno, t, d, hexdata = row.split("\t")
        arrow = "PHONE→HU" if d == "0x00" else "HU→PHONE"
        for ftype, seq, payload, crc_ok in deframers[d].feed(bytes.fromhex(hexdata)):
            bad = "" if crc_ok else " CRC-ERR"
            if ftype == 1:
                if args.acks:
                    print(f"{float(t):9.3f} #{fno} {arrow} ACK seq={seq}{bad}")
                continue
            try:
                msg = msgpack.unpackb(payload, raw=False, strict_map_key=False)
            except Exception as e:  # noqa: BLE001
                print(f"{float(t):9.3f} #{fno} {arrow} seq={seq}{bad} undecodable ({e}): {payload[:40].hex()}")
                continue
            name = WAMP.get(msg[0], str(msg[0])) if isinstance(msg, list) and msg else "?"
            body = json.dumps(to_jsonable(msg, args.full), ensure_ascii=False)
            print(f"{float(t):9.3f} #{fno} {arrow} seq={seq}{bad} {name} {body}")


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Drive WebMini's remote mode via the relay on the user's VPS.

Usage: remote.py "<action> [args...]" [timeout_seconds]
Actions: open <url> | opennew <url> | text | info | taplist | tap <text> |
         input <n> <value> | enter | back | reload | switch <n>
Prints the reassembled result from the phone.
"""
import json
import sys
import time
import urllib.request

import os
RELAY_FILE = "/home/hatch/workspace/webmini/remote-relay-worker.txt"
if not os.path.exists(RELAY_FILE):
    RELAY_FILE = "/home/hatch/workspace/webmini/remote-relay.txt"
BASE = ""
with open(RELAY_FILE) as f:
    for ln in f:
        if ln.startswith("base="):
            BASE = ln.strip().split("=", 1)[1]
assert BASE, "relay base missing"

# The VM's HTTP proxy cannot reach the VPS relay; connect directly.
if "workers.dev" in BASE:
    OPENER = urllib.request.build_opener()
else:
    OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))



import subprocess
UA_STR = "Mozilla/5.0 (Linux; Android 14; POCO C75) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Mobile Safari/537.36"

def curl_post(path: str, body: str):
    out = subprocess.run(
        ["curl", "-s", "--max-time", "25", "-X", "POST", BASE + path,
         "-H", "User-Agent: " + UA_STR,
         "-H", "Content-Type: text/plain; charset=utf-8",
         "--data-binary", body],
        capture_output=True, text=True, timeout=30)
    return out.stdout

def curl_get_res():
    out = subprocess.run(
        ["curl", "-s", "--max-time", "25", BASE + "/res",
         "-H", "User-Agent: " + UA_STR],
        capture_output=True, text=True, timeout=30)
    return json.loads(out.stdout)

def post(path: str, body: str):
    if "workers.dev" in BASE:
        return curl_post(path, body)
    req = urllib.request.Request(
        BASE + path,
        data=body.encode("utf-8"),
        headers={"Content-Type": "text/plain; charset=utf-8", "User-Agent": "Mozilla/5.0 (Linux; Android 14; POCO C75) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Mobile Safari/537.36"},
        method="POST",
    )
    with OPENER.open(req, timeout=20) as r:
        return r.read().decode("utf-8")


def get_results():
    if "workers.dev" in BASE:
        return curl_get_res()
    req = urllib.request.Request(BASE + "/res", headers={"User-Agent": "Mozilla/5.0 (Linux; Android 14; POCO C75) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Mobile Safari/537.36"})
    with OPENER.open(req, timeout=20) as r:
        return json.loads(r.read().decode("utf-8"))


def main() -> int:
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    cmdline = sys.argv[1]
    timeout = int(sys.argv[2]) if len(sys.argv) > 2 else 90

    get_results()  # drain stale results
    cmd_id = str(int(time.time() * 1000))
    post("/cmd", f"CMD {cmd_id} {cmdline}")

    parts = {}
    total = None
    deadline = time.time() + timeout
    while time.time() < deadline:
        for msg in get_results():
            if msg.startswith(f"RES {cmd_id} "):
                head, _, chunk = msg[len(f"RES {cmd_id} "):].partition(" ")
                try:
                    p, t = head.split("/")
                    parts[int(p)] = chunk
                    total = int(t)
                except Exception:
                    pass
                if total and len(parts) >= total:
                    print("".join(parts[i] for i in sorted(parts)))
                    return 0
            elif msg.startswith(f"OK {cmd_id} ") or msg.startswith(f"ERR {cmd_id} "):
                print(msg)
                return 0
        time.sleep(1)
    if parts:
        print("".join(parts[i] for i in sorted(parts)))
        print(f"[partial: {len(parts)}/{total} parts]", file=sys.stderr)
        return 0
    print(f"[no reply within {timeout}s]", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Install the debug APK on a Light Phone III through its Tool Manager, over plain HTTP.

The phone plugged in by USB shows up as lightphone-XXXX.local (link-local 169.254.x.x) and its
Tool Manager answers HTTP on port 54448, while `./gradlew :tool:uploadTool` only speaks HTTPS.
Same signed requests as that task.

Usage: python3 tool/scripts/upload_tool.py http://lightphone-4422.local:54448 device/auth-key.txt
"""
import hashlib, hmac, re, sys, time, urllib.request

PKG = "com.gauthierhien.split"
APK = "tool/build/outputs/apk/debug/tool-debug.apk"


def call(base, key, method, path, body=None):
    ts = str(int(time.time() * 1000))
    sig = hmac.new(key, f"{method}\n{path}\n{ts}".encode(), hashlib.sha256).hexdigest()
    data = (body or b"") if method == "POST" else None
    req = urllib.request.Request(base + path, data=data, method=method,
                                 headers={"X-Tm-Timestamp": ts, "X-Tm-Signature": sig})
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read().decode()


def last_update(base, key):
    m = re.search(rf'"packageName":"{re.escape(PKG)}","lastUpdateMillis":(\d+)',
                  call(base, key, "GET", "/api/data/developer/toolMeta"))
    return m and m.group(1)


base, keyfile = sys.argv[1].rstrip("/"), sys.argv[2]
if len(sys.argv) > 3:
    APK = sys.argv[3]  # e.g. tool/build/outputs/apk/release/tool-release.apk
key = bytes.fromhex(open(keyfile).read().strip())
before = last_update(base, key)
name = f"{PKG}.apk"
call(base, key, "POST", f"/api/upload/developer/apkInbox/{name}", open(APK, "rb").read())
call(base, key, "POST", f"/api/notify/developer/apkInbox/{name}")
for _ in range(60):
    time.sleep(2)
    after = last_update(base, key)
    if after and after != before:
        print(f"{PKG} installed (lastUpdateMillis={after})")
        sys.exit(0)
sys.exit("Timed out waiting for the install")

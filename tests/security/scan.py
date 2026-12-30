#!/usr/bin/env python3
"""Static security and hardening checks for ChopChop."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
failures = []


def check(ok, message):
    status = "PASS" if ok else "FAIL"
    print(f"{status}  {message}")
    if not ok:
        failures.append(message)


manifest = (ROOT / "android/app/src/main/AndroidManifest.xml").read_text()
main = (ROOT / "android/app/src/main/java/app/chopchop/tools/MainActivity.java").read_text()
service = (ROOT / "android/app/src/main/java/app/chopchop/tools/ChopService.java").read_text()
html = (ROOT / "android/app/src/main/assets/index.html").read_text()
routes = (ROOT / "android/app/src/main/assets/assets/routes-DfOEPV5z.js").read_text()

check('android:allowBackup="false"' in manifest, "backup disabled")
check("WRITE_EXTERNAL_STORAGE" in manifest and 'maxSdkVersion="28"' in manifest, "legacy storage permission scoped")
check("android.permission.INTERNET" not in manifest, "no INTERNET permission for a local tool")
check("request.grant(request.getResources())" not in main, "WebView does not grant every permission blindly")
check("callback.invoke(origin, true, false)" not in main, "geolocation is origin-checked")
check("shouldOverrideUrlLoading" in main, "WebView navigation is allowlisted")
check("isAppUri" in main, "bridge origin helper present")
check("grok.com" not in html, "no remote Grok script in the APK shell")
check("fonts.googleapis.com" not in html, "no remote font dependency")
check("Content-Security-Policy" in html, "CSP present")
check((ROOT / "android/app/src/main/assets/manifest.webmanifest").exists(), "local web manifest exists")
check("unregisterTorchCallback" in service, "torch callback unregistered")
check("unregisterListener(this)" in service, "sensors cleared before re-register")
check("wakeLock.acquire(WAKE_MS)" in service, "wake lock has a timeout")
check("onTriple" in service, "closed-app SOS path exists")
check("{id:`camera`,label:`Camera`}" in routes, "in-app Camera target opens camera, not lens")
check("{id:`lens`,label:`Lens`}" in routes, "in-app Lens target is available")
check("Origin OS will not run these in the background." not in routes, "background-gesture copy corrected")

if failures:
    print(f"\n{len(failures)} security checks failed")
    sys.exit(1)
print("\nAll security checks passed")

# ChopChop

Gestures for the vivo X200T, including while the app is closed. Version 1.4.0.

- Two chops toggle the flashlight.
- Three chops fire SOS on the LED.
- Two wrist twists open the camera.
- Two taps on the back open Camera, Light, Compass, Level, or Lens.

## Install

Download [ChopChop.apk](ChopChop.apk).

1. Tap **Arm gestures without opening the app**.
2. Allow notifications, unrestricted battery, **Autostart**, and **Allow popups**.
3. Leave the **Chop is armed** notification up.

Without the popup permission, a twist or back tap shows a notification you tap once. Origin OS will not run these if Autostart is off.

Package: `app.chopchop.tools`

## Tests

From the repo root, with a JDK and the Android SDK:

```
cd android && ./gradlew test
```

UI, scenario, security, and performance checks:

```
python3 -m http.server 8765 --directory android/app/src/main/assets
node tests/ui/run.mjs
python3 tests/security/scan.py
```

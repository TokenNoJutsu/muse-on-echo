# Voice Desk on the Echo (retired)

> **Retired on December 29, 2026,** and removed from the Echo. [Muse on the Echo Show 5](../../../muse-echo/README.md) took its place. The commands below run from `archive/voice-desk`.

A full-screen Android app that shows Voice Desk on an Echo Show 5 (2nd generation, `cronos`) running LineageOS 18.1. The Mac does the listening, thinking and speaking. The Echo reaches it through the USB cable, so there is no Wi-Fi password, certificate or public address involved.

**Status, December 29, 2026:** running on the Echo as its home screen. Typed questions, the Mac's answers and spoken replies work there. The microphone records on the Echo, but a person's spoken question has not been confirmed yet.

## Everyday use

```sh
echo-app/start-at-login.sh
```

This keeps the Echo working whenever the Mac is on and connected. It starts the Mac side and restores the link when the Echo restarts or the cable is replugged. The Echo shows a waiting screen until then. Use `--off` to remove it. The log is `~/Library/Logs/voice-desk-echo.log`.

It runs `connect.sh`, which also works by itself. Add `--install` to that one to install the app, allow the microphone and make Voice Desk the home screen. It only talks to a `cronos` device.

**Hey Muse** in the assistant menu opens the separate Muse app when that is installed. The Home button comes back to Voice Desk. The Muse app is paired and listens for "Hey Muse" while it is on screen. It turns the display off after about 30 seconds in a dark room.

The **button on top** cuts the microphone in hardware. Voice Desk then shows "Microphone is off". LineageOS also treated it as a power button, so one press muted the microphone and put the screen to sleep. [`top-button.sh`](../../../device/top-button.sh) made it only a microphone switch.

The Echo cancels its own speaker from its microphone, so playing a recording on the Echo cannot test the microphone. Use a voice in the room.

Do not make the page list devices (`enumerateDevices`) or ask for the camera. The camera driver in this LineageOS build crashes WebView 146 when it does. Using only the microphone is fine.

## Build

`echo-app/build.sh` needs the Android SDK (platform 30, build-tools 37) and JDK 21. The signing key is `~/Workspace/echo-show5-kit/voice-desk.keystore`. Keep it, or later builds cannot update the installed app.

## Preparing the Echo

The scripts for the unlock and LineageOS are described in [the device notes](../../../docs/DEVICE.md#scripts), and the steps in the [setup guide](../../../docs/SETUP.md).

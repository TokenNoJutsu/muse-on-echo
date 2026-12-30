# Troubleshooting

## What the Echo says

| On the screen | What it means | What to do |
| --- | --- | --- |
| No valid SDK token on this device | The app has no token, or it was cut off when copied | Run `./install.sh --token` again |
| Pairing closed – tap to open again | Pairing is open for 10 minutes at a time | Tap the clock |
| Bluetooth is not available | Pairing needs Bluetooth | `adb shell svc bluetooth enable`, then tap the clock |
| Removed in the Muse app, or Muse no longer knows this Echo | It was removed in the Muse app, or the pairing expired | Tap the clock and pair it again. Timers and alarms are gone, so set them again |
| Reaching Muse | No connection to Muse right now | Wait a minute: the app repairs the Wi-Fi by itself. If it stays, check your internet |
| Mic is off. Press the button on top. | The microphone is cut in hardware | Press the button on top |
| Can't hear "Hey Muse". Tap the clock to talk. | The wake word isn't running | Tap the clock to talk. Restart the Echo if it stays |
| Setting the clock | The Echo has no clock battery and waits for the time from the internet | Wait. If it stays, check your internet |
| Not saved | Muse didn't confirm a tap within 150 seconds | Check in the Muse app whether it was recorded, then tap again |

## Setup

The commands on this page are for a Mac. On Windows, use `powershell -ExecutionPolicy Bypass -File install.ps1` with `-Token` or `-Serial <serial>`, and `top-button.ps1` the same way. The [Windows page](WINDOWS.md) has its own table for the unlock. In the downloaded folder the scripts lie side by side: `bash install.sh`, `bash top-button.sh`.

| What happens | What to do |
| --- | --- |
| `fastboot-probe.sh` never finds the Echo | Run `which timeout` first. If it says `not found`, run `brew install coreutils`. Then use a USB cable that carries data, and repeat [step 2](SETUP.md#2-check-your-echo) in that order |
| The check ends with `VERDICT stop` | Don't go on. The line says why. `already unlocked` means that the unlock has worked before: hold volume up while plugging in the power to get to TWRP |
| The unlock ends in an unexpected way | See the table in [step 3](SETUP.md#3-unlock-the-echo) before you touch anything |
| `the Echo is not in TWRP`, or `expected exactly one adb device` from `install-os.sh` | Pull the power, hold volume up, and plug the power back in. Check the USB cable, and unplug other Android devices |
| `sdkmanager` can't find Java | Run the `export JAVA_HOME` line from [step 6](SETUP.md#6-get-the-app) in the same window |
| `Signing key not found` | Run `export MUSE_KEYSTORE=~/muse-echo.keystore` in every new Terminal window. Only the first time, make a key as in [step 6](SETUP.md#6-get-the-app) |
| `The app on the Echo was signed with another key` | You mixed the downloaded app with one you built. Stay with the one that is on the Echo, or build with the key you used the first time. If that isn't possible, `adb uninstall com.musenative.app` clears the way, but you have to pair again |
| `Expected exactly one device` | Run `adb devices`. If the list is empty, turn on USB debugging on the Echo. Unplug other Android devices, or name the Echo: `./install.sh <serial>` |
| `adb devices` says `unauthorized` | Allow the computer on the Echo's screen |
| The Echo isn't in the Muse app's list | Turn on **Allow community devices** under **Settings → Devices → Developer mode**, and keep the phone close |

## Everyday use

| What happens | What to do |
| --- | --- |
| The island never shows my medicine | The checklist item needs a time. Ask Muse to add one |
| Today or Spaces is empty or old | Tap the time of the last update to ask again. Check that your calendar is connected in the Muse app |
| The first answer after an outage is slow | Muse was asleep. Wait and don't touch the screen: the app wakes it and keeps trying for 90 seconds |
| Muse answers itself | Something near the Echo is playing speech loudly |
| The screen doesn't go dark at night | It dims between 10 pm and 6 am, after half a minute in a really dark room. One lamp can be enough to keep it on |
| Pressing the button on top turns off the screen | Run `./device/top-button.sh` |
| I can't get to the settings | Swipe down from the top edge two or three times in a row, then tap the gear at the bottom right |

## Looking at the log

With USB debugging on:

```sh
adb shell "logcat -d | grep MuseNative | tail -50"
```

`registered with the Muse` means the link works. Read the log before you post it anywhere, because it can contain details about your network.

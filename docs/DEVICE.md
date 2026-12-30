# The Echo itself

As of December 29, 2026.

| | |
| --- | --- |
| Model | Echo Show 5, 2nd generation (2021), codename `cronos`, 960 × 480 screen, about 1 GB of memory |
| System | LineageOS 18.1 (Android 11, 32-bit), unofficial build. Amazon's software and its updates are gone |
| Bootloader | Unlocked with the published amonet-cronos 2.0.2 procedure |
| Home screen | [muse-echo](../muse-echo/README.md), the only app added |
| Backup | Taken after the unlock and before LineageOS, 16 areas verified by checksum. Private, because it holds device identifiers. The bootloader in it is the unlocked one, and firebreak restores only the user data from it on this model. For the way back to Amazon's software, see [the setup guide](SETUP.md#going-back-to-alexa) |

**Never write the LK, TEE1 or preloader areas by hand.** A mistake there is permanent. For other boot problems after the unlock, the [XDA thread](https://xdaforums.com/t/unlock-root-twrp-unbrick-amazon-echo-show-5-2nd-gen-2021-cronos.4772596/) describes a rescue mode, not tried here.

## Settings that matter

- **Top button.** It cuts the microphone in hardware. LineageOS also treated it as the power button, so [`top-button.sh`](#scripts) changed that. `--undo` reverses it.
- **Screen.** It stays on while powered. The app sets its own brightness.
- **Screen lock.** With a lock set, the Echo waits at the lock screen after every restart. Settings → Security → Screen lock → None avoids that.
- **Debugging.** Installing the app and changing the top button need USB debugging, and the top button also needs rooted debugging. An approved computer has full access to the Echo, so turn both off under Settings → System → Developer options when they are not needed. Daily use needs neither.
- **Clock.** There is no clock battery. The time comes from the internet after a power cut.

## Known faults of this build

- The Wi-Fi radio sometimes stays joined while nothing gets through. The app repairs that by itself.
- The camera crashes WebView 146. The Muse app uses neither.

## Scripts

Everything in [`device/`](../device). The [setup guide](SETUP.md) says when to use which. Scripts that rewrite or erase the Echo refuse to start without the words `I-HAVE-OWNER-GO-AHEAD`.

| Script | What it does | Changes the Echo |
| --- | --- | --- |
| `fastboot-probe.sh` | Reads the bootloader version and says whether the unlock can work | No |
| `unlock.sh` | Repeats that check, then rewrites the bootloader and stops in TWRP. It uses `unlock-to-twrp.exp` | **Yes, and a failure can be permanent** |
| `install-os.sh backup` | Copies the Echo's software and checks the copy | No |
| `install-os.sh install` | Erases Fire OS and installs LineageOS, only with a checked backup | **Yes** |
| `top-button.sh` | Makes the top button only a microphone switch. `--undo` reverses it. `top-button.ps1` is meant to do the same on Windows, not fully tested, with `-Undo` | One small file |
| `look.sh`, `film.sh` | Photograph the Echo with a webcam during tests. The camera's name and the crop are fixed in the script | No |

The unlock and install scripts write a log. `ECHO_LOG=~/echo-log.txt` in front of a command chooses the file.

## Buttons while the power is plugged in

| Hold | Starts |
| --- | --- |
| All three top buttons, before the unlock | Fastboot |
| Volume up, after the unlock | TWRP, the recovery system |
| Volume down, after the unlock | Fastboot, unlocked |

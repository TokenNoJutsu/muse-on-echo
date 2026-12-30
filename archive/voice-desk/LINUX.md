# Voice Desk · Linux desktop and kiosk (retired)

> Part of [Voice Desk](README.md), retired on December 29, 2026. Kept for reference.

This package is a graphical client for a Linux system with an existing desktop session. It includes a local home screen, offline notes, hardware checks, a browser launcher and the web interface. It contains no operating system, boot files, hardware drivers or firmware.

## First run without a network

Extract the archive and use an ordinary desktop account. Keep the files together. The launcher needs a POSIX shell, common Unix utilities, Chromium or Firefox, and an X11 or Wayland session. There is no Python or Java requirement for the Linux screen.

```sh
cd Voice-Desk-Linux-1.0.0
sha256sum -c SHA256SUMS
./voice-desk --check
./voice-desk --desktop
```

If the archive manager omitted the executable bit, use `sh voice-desk --desktop`. Opening `web/index.html` directly in a modern browser also works. Files on a Linux machine with a text console alone will still need a graphical session to show the interface.

1. Read the clock. It uses the Linux system’s clock and local time zone.
2. Enter a note and press the arrow. Use the keyboard icon if the desktop has no touch keyboard. **Done** fills the field without submitting. Tap the X to clear a displayed note. Notes live in the current page and disappear on reload.
3. Select **Screen check**. Play the quiet test tone to check the speaker. Select **Test mic** only when you want to measure sound for four seconds. The level test runs locally and releases the microphone. Some browsers disable microphone access from a local file.
4. Select **Voice Desk → Display options** for the available fullscreen and wake-lock controls.

The offline page has no external dependencies and makes no web requests. A browser or operating system may independently make network connections. Use the physical network policy you intend for the device. The launcher writes its own browser profile under `$XDG_DATA_HOME/voice-desk` or `~/.local/share/voice-desk` when launched. It does not change login settings.

## Kiosk mode

```sh
./voice-desk --kiosk
./voice-desk --browser firefox-esr --kiosk
```

Choose one command. The first automatically finds a supported browser. The second explicitly selects Firefox ESR. [Chromium kiosk](https://www.raspberrypi.com/tutorials/how-to-use-a-raspberry-pi-in-kiosk-mode/) and [Firefox kiosk](https://support.mozilla.org/en-US/kb/firefox-enterprise-kiosk-mode) display the page fullscreen. Keep a keyboard or an existing desktop session available for the first trial. Exit the browser using the desktop window-close shortcut, commonly Alt+F4. A kiosk window alone does not restrict access to the operating system.

## Connect to the Mac when authorized

The current Echo should stay disconnected until the owner approves a network trial. A different computer running Linux can use the same client. To try AI, the Mac host must be running with its optional HTTPS listener and a certificate the client trusts. See **Optional second-screen trial** in the host package’s DEVICE.md. Use the HTTPS origin printed on the Mac. The following is an example only.

```sh
./voice-desk --kiosk --url https://desk.example.com:8765
```

Alternatively, select **Voice Desk** and enter the address on the local screen. The **Keyboard** button starts the address with `https://`. No question or note is sent by opening that address. Do not proceed past certificate warnings. Enter the eight-digit pairing code from the Mac after the page loads. The **Keypad** button supports touch-only entry.

- **Muse** is the first choice. The Mac receives a draft for a person to review. On the Mac, select the envelope and use the copy, paste and return controls. The text goes to Muse only when the person sends it in the app.
- **On-device** runs on the Mac. The Linux display can type or dictate, then receive text and speech. If capture is unavailable, use typing.
- **Direct personal Muse** needs a separately paired Linux Muse Gadget host. The screen itself does not require that SDK. It is not bundled, installed or active in the default configuration.

## Desktop shortcut

From the final extracted location, generate a desktop entry if wanted. This writes one new shortcut into the current directory. It does not create an autostart service.

```sh
./voice-desk --desktop-entry > Voice-Desk.desktop
```

For a connected shortcut, supply the verified `--url` before `--desktop-entry`. The generated file includes the absolute path of the launcher. Regenerate it if the folder moves. A new pairing code, password or token should never be placed in the URL.

## What was tested

The static client ran directly from disk in headless Chromium on macOS. The screen, local note, clearing, muted tone and rejection of a plaintext address passed with zero page HTTP requests. The POSIX launcher was tested with stand-in Chromium and Firefox commands, paths containing spaces, simulated X11 and Wayland variables, and invalid URL cases. A live Linux desktop, physical Echo panel, speaker, microphone and touchscreen still need testing on the target hardware.

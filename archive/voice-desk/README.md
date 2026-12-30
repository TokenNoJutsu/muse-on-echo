# Voice Desk for Echo Show 5 (retired)

> **Retired on December 29, 2026.** The Echo now runs [Muse on the Echo Show 5](../../muse-echo/README.md) instead. Voice Desk is no longer installed on the Echo, and its login service on the Mac is gone. The files stay for reference. The text below was written at different times, partly before the Echo was unlocked, and is out of date.

A Mac-hosted voice and touch interface designed for the 2021 Echo Show 5. It opens with **Muse** selected. It runs on the Echo itself, now unlocked and running LineageOS 18.1, with the Mac doing the AI work.

![Mac browser test of Voice Desk at 960 by 480](assets/voice-desk.png)

## Linux desktop or kiosk

The [Linux client](LINUX.md) opens a local clock, note and hardware test without a network or AI account. Run `sh voice-desk --desktop` or `sh voice-desk --kiosk` in a graphical Linux session. A separate Mac host handles AI and speech once the display has an approved connection. No access to the Echo is needed to preview [the offline page](web/index.html).

## On the Echo itself

The [Echo app](echo-app/README.md) shows Voice Desk full screen on an unlocked Echo running LineageOS, over the USB cable. It runs on the Echo, where typed questions and spoken replies work. The microphone test on the Echo is still to come.

## Try it on the Mac

1. Double-click [Start Voice Desk.command](Start%20Voice%20Desk.command) in Finder. Keep its Terminal window open. To stop, press Control-C in that window.
2. Type a short question, or tap **Tap to talk**, speak, then tap **Done**. Review the text before pressing the arrow. Dictation is limited to 20 seconds.
3. In **Muse → Mac handoff**, use **Copy & open Muse**. Paste the question into the Mac app and send it yourself. Copy the answer back into Voice Desk, select **Show reply**, then **Play reply**. The copy button replaces the clipboard contents. The page never reads the clipboard in the background.
4. For a fully local conversation, select **Muse → On-device**. This uses Apple’s model on the Mac. Its answers are labeled separately. The speaker button toggles automatic playback, which starts off.

**Check this screen** in the assistant menu reports the viewport, plays a voice sample on demand and offers a four-second microphone level test. The test never uploads audio. If microphone capture is unavailable, typing still works.

## Use it as an app

On a compatible browser, open **Muse → Display options**. Choose **Full screen** or **Keep awake** if supported. The system can release the wake lock when the page is hidden. **Save offline screen** stores the clock and controls on that browser. Use **Install app** if the browser offers it, or its built-in Add to Home Screen command. [Web app installation support](https://developer.mozilla.org/en-US/docs/Web/Progressive_web_apps/Guides/Making_PWAs_installable) varies. A regular browser tab remains usable.

Use a stable address when installing. The launcher defaults to `http://127.0.0.1:8765` on the Mac. A second device needs the host’s trusted HTTPS address. Its own loopback address cannot reach the Mac. No device has been enrolled.

With a saved screen, a reload during a host outage shows the clock and allows a temporary draft. **Reconnect** keeps the current draft without submitting it. Closing or reloading clears the text. AI, dictation and reply speech require the Mac. **Remove offline screen** deletes the interface cache. Remove the app in the browser separately if desired.

## What runs where

| Feature | How it works | Current status |
| --- | --- | --- |
| Mac handoff | The user reviews text, opens the installed Muse app and pastes the answer back | Installed app detected. Browser flow tested with simulated clipboard and app actions |
| Direct personal Muse | An explicitly configured, paired Muse Gadget host sends confirmed questions to a dedicated side chat | Connector implemented and tested against a stand-in. No live connection to the account |
| Local conversation | Apple Foundation Models on the Mac, with up to three recent turns of context | Real question and answer verified |
| Dictation and playback | Local Whisper base.en and macOS speech synthesis | Verified through the browser with synthetic speech and muted playback |
| Echo touchscreen | A future connection from Amazon Silk to a private HTTPS listener | Pending physical device test. No USB display or audio interface was available in normal boot |

The launcher's default listener binds to the Mac's loopback address. No account keys, Muse SDK token, public endpoint, cloud speech service, or Echo modifications are required for the Mac preview. Choosing Muse never silently switches providers.

See the older notes in [DEVICE.md](DEVICE.md) for the hardware evidence, optional direct connector, private display test and remaining decisions.

## Run and verify from Terminal

Use Python 3.10 or newer. Run these from the project directory.

```sh
python3 -B desk.py --check
python3 -B desk.py --open
```

On supported Macs the host builds the included [Swift helper](assistant.swift) locally with Xcode when needed. The on-device provider needs macOS 26 or later and an available Apple Intelligence model. Dictation uses an existing `whisper` command, `ffmpeg`, and `~/.cache/whisper/base.en.pt`. The program supplies the local checkpoint path and does not fetch weights. Without these prerequisites, individual capabilities are hidden or unavailable. It does not install packages.

## Tests

```sh
python3 -B -m unittest discover -s tests -v
node tests/screen.cjs
node tests/link.cjs
node tests/offline.cjs
node tests/kiosk.cjs
```

The Python suite uses the standard library and an ephemeral loopback-only TLS fixture when OpenSSL is available. The browser tests require an existing Playwright Core and compatible Chromium. For a cached installation, set `NODE_PATH` to the parent of `playwright-core` and `PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH` to its local headless shell. The speech test also needs the Mac prerequisites above. The tests use fake app actions, a synthetic voice stream, a fixture client and loopback servers. No live Muse request, account token, camera, external microphone or Echo is needed.

Use `python3 -B release.py` to rebuild the Linux client archive and the complete Mac host / source ZIP. Each has an internal file manifest and a separate SHA-256 checksum in `dist/`.

[Verification record](TESTING.md) · Created in [T3 Code](https://t3.codes).

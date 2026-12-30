# What was checked in Voice Desk

Test date 2026-12-28 on an Apple Silicon Mac. The Echo remained on its existing software throughout. No Muse message, pairing request or firmware package was sent to it.

## Results

| Check | Result |
| --- | --- |
| Clean launcher | Built the Swift helper from source in a new folder with spaces. Detected the installed Muse desktop app, the Apple language model, Whisper and speech output. |
| Local speech round trip | The Mac synthesized “What color is a ripe lemon?” as test input. The browser recorded a synthetic MediaStream, converted it to mono PCM, and Whisper recovered the question. The Apple model replied “A ripe lemon is yellow.” Chromium completed muted playback of a 1.48-second WAV. |
| Microphone safeguards | Canceling the synthetic recording stopped the input with no upload. The independent four-second input meter detected sound without sending audio to the host. The typed fallback worked when the microphone API was absent. |
| Chromium layouts | Passed at 960 × 480, 960 × 380, 800 × 400, 640 × 320, 480 × 240, 390 × 844 and 1280 × 720. The browser viewport is only an approximation of the Echo. |
| WebKit | A separate, nonpersistent Mac WebKit view at 960 × 480 loaded the handoff screen and canceled a draft. |
| Muse handoff | The single-screen test used substitute clipboard and app-open actions. The two-page test simulated pairing, a draft reaching the Mac, manual review and a returned answer. No contact with a real Muse account. |
| Direct Muse | A command fixture checked standard input, UUID side chats, isolation, timeout handling and partial replies. A browser fixture verified explicit confirmation before submission. There is no paired host yet. |
| Private sharing | Actual TLS over loopback with a temporary test certificate, a single-use code and a secure session cookie. Ten Python tests covered request rejection, a full 20-second audio body, input limits, handoff expiry, cancellation and the adapter. No LAN service was activated. |
| Offline screen | Verified manifest icons and the static cache allowlist, simulated offline reload, kept a transient unsent draft on reconnection and removed the cache. |
| Linux launcher | Four additional tests used stand-in browser programs to check desktop and kiosk arguments, Wayland and X11 detection, shortcut output, file URI escaping and malformed addresses. |
| Linux client | Chromium on macOS opened the extracted page from disk and exercised the clock, local notes, clearing on reload and test tone with zero HTTP requests from the page. |
| Touch-only use | Typed a draft and HTTPS address with the built-in keyboard. Verified Shift, symbols, deletion and cancellation. Completed the simulated pairing form with the numeric keypad. Done never submitted a draft. |
| Device | Actual Linux and physical Echo testing remain pending. Echo microphone access, playback, automatic start, internet-free Silk launch and alternate firmware compatibility remain unverified. |

## Echo app, December 29, 2026

On the Echo itself (LineageOS 18.1, WebView 146):

| Check | Result |
| --- | --- |
| Unlock, full backup, LineageOS install | Done. 16 copied areas match their checksums, 4 rebuild from Amazon's 8892 file |
| Typed question, Mac answer, spoken reply | Passed |
| Switch to the real Muse app and back with Home, 6 returns | Passed, after a fix for a leftover navigation bar |
| Hardware microphone switch shown on screen, both states | Passed. The screen stays on when it is pressed |
| Speaker | Passed. Test tones measured with a separate microphone |
| Voice conversation with recorded speech fed to the page | Passed |
| A person's question through the Echo's microphone | Not tested |
| Room noise | Gives "I couldn't hear a question" instead of invented text |
| Muse pairing, and reconnecting after a restart | Passed. A spoken Muse conversation is not tested |
| Login service, dropped USB link | Passed. The link came back within 7 seconds |
| WebView crash when a page lists devices or asks for the camera | Known fault in this LineageOS build. Voice Desk does neither |

Earlier, on an Android 11 emulator at 960 × 480 with WebView 83:

| Check | Result |
| --- | --- |
| Waiting screen, then automatic connection when the USB link appears | Passed |
| Microphone permission, synthetic question, Mac answer and spoken reply | Passed |
| Camera request | Refused, as intended |
| Install, microphone grant, home screen and link repair with `connect.sh` | Passed |
| Hey Muse switch and Back | Passed with a stand-in app |
| The real Muse app | Not run. It is 32-bit and the emulator is 64-bit only |
| `install-os.sh` refusals and order of steps | Passed against a fake Echo |

## Reproduce

Use the commands in [README.md](README.md). The standalone WebKit check accepts the loopback URL of a running Mac preview.

```sh
/usr/bin/swift tests/WebKitCheck.swift http://127.0.0.1:8765
```

The [screenshot](assets/voice-desk.png) shows the Mac browser test page.

## Verify the app archive

Run the following in the directory containing the archive and its accompanying checksum file.

```sh
shasum -a 256 -c Voice-Desk-1.0.0.zip.sha256
shasum -a 256 -c Voice-Desk-Linux-1.0.0.tar.gz.sha256
```

After extracting, run `shasum -a 256 -c SHA256SUMS` from inside the Voice Desk directory to check the individual files. These are local build checksums for Voice Desk only. They do not authenticate an operating system, hardware vendor release or unrelated download.

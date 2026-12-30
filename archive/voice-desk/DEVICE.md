# Voice Desk notes from before the unlock (outdated)

Written while the Echo still ran Amazon's software. Kept for reference only.

## Decision at that time

Keep the Echo on its existing software and disconnected from networks until the owner authorizes a device test. All implementation and verification so far ran on the Mac. The Echo's bootloader status is unknown.

The Mac identified **Amazon Alexa** over USB with vendor and product IDs `1949:01e1`. In normal operation, macOS exposed no Echo microphone, speaker, camera or video display. A webcam independently showed the normal home screen. The screen did not establish whether Wi-Fi was connected.

The [second-generation display](https://www.digitaltrends.com/home/echo-show-5-1st-gen-vs-2nd-gen/) is 960 × 480. Browser toolbars and display scaling can reduce usable space. [Amazon documents Silk for Echo Show](https://docs.aws.amazon.com/silk/latest/developerguide/what-is-silk.html). Its documentation does not establish that this unit can start Silk without internet access, keep a page open indefinitely or share its microphone with a webpage.

## Connecting personal Muse

The Mac handoff works without a server account. Choose it for the first trial. The desktop app and a paired Muse Gadget are different integrations.

For direct replies, [Meta’s Linux Gadget SDK](https://github.com/meta/muse-gadget-sdk/blob/main/linux/README.md) exposes a supported chat command. It requires a paired device, a Muse SDK token and the phone app for setup. The standard SDK can run commands and change files as its configured Linux user. Review that access before provisioning anything. A separate, limited-purpose Linux account on a dedicated host is preferable to an account with access to personal or work files. This project does not install the SDK, request credentials or pair the host.

When an authorized, paired Linux host already exists, use its configured SSH alias in place of `muse-box`. The Mac must already trust the host key and have noninteractive access to the account allowed to use the Muse Gadget service.

```sh
python3 -B desk.py --open --muse-ssh muse-box
```

A machine that already runs the paired client itself can instead use `--muse-local`. On Linux the Apple language model and macOS speech output are unavailable. A Mac front end with an existing paired host keeps those features.

- The browser asks before each direct submission. The adapter uses the official [Muse Gadget client](https://github.com/meta/muse-gadget-sdk/blob/main/linux/src/musegadget/cli.py) with a fresh side-chat ID, a 60-second reply wait and the question on standard input. Follow-ups keep the same side chat until a new one is started.
- A configured connector does not establish that the host is awake or paired. To check the live integration later, review a harmless question such as “Reply with the name of one color. Take no other action.” Then confirm the new side chat in Muse.
- If a submission times out, check the side chat before retrying. The terminal never resends automatically. A partial answer is labeled.
- A confirmed message goes to the personal Muse service and can cause actions with the permissions of the connected agent. Starting a new chat or stopping Voice Desk does not erase messages from Muse. No Meta Model API key is used.

## Optional second-screen trial

**Do not run this on the Echo while the no-network instruction is in effect.** A future trial needs a separate decision to allow the device to reach the Mac. Amazon says [internet-connected Echo devices update automatically](https://digprjsurvey.amazon.com/csad/help/node/GMB5FVUB6REAVTXY?theme=light). Preserve the current software by keeping general internet access out of the test. If Silk requires internet access, stop the trial.

1. Confirm that a spare phone or tablet can load the private page first. A trusted HTTPS certificate matching a private DNS record is required. Use an existing certificate and key held on the Mac. Never copy the private key to a client or into this repository.
2. Run the host with the private IPv4 address, local DNS name and certificate paths for that approved network. The following values are examples. Sharing is explicit and the default launcher never enables it.

```sh
python3 -B desk.py --open --port 8765 \
  --share 192.168.50.10 --name desk.example.com \
  --cert /path/to/fullchain.pem --key /path/to/private-key.pem
```

3. Use the exact HTTPS address printed in Terminal. Stop at any certificate warning. Enter the one-use eight-digit code on the second screen. The code expires in five minutes or after five failed attempts. The paired session lasts up to eight hours or until the server stops. A restart invalidates the session.
4. For a later wired Echo trial, [Amazon Devices support for this exact generation](https://www.bestbuy.com/site/questions/amazon-echo-show-5-2nd-gen-2021-release--smart-display-with-alexa-and-2-mp-camera-charcoal/6461319/question/7d7b019e-6d98-357e-8cfc-952134f469d5) describes a micro-USB Ethernet adapter. That would replace the current USB cable and would itself be a network connection. No adapter or particular chipset has been tested. First verify the isolated segment has no route to the internet and can reach only the necessary local services.
5. If Silk opens, use **Muse → Check this screen**. Confirm the displayed viewport, test typed input and play the sample. Test the microphone only when someone is present to grant permission and speak. [Browser microphone capture](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/getUserMedia) requires a secure context and user permission. Keep typing available if Silk declines.
6. Send a harmless draft for review. On the Mac, tap the envelope, review the draft, open Muse and paste the reply back. The paired screen receives the reply. A pending draft expires after ten minutes. The direct connector is a separate opt-in.
7. Check whether the page stays visible after idle time. If Silk returns to the home screen, note the elapsed time. No kiosk mode or always-on microphone is assumed.

On any future OS with a current compatible browser, the same URL is the app entry point. After the device test is authorized and the screen is paired, try **Muse → Display options** for fullscreen, wake lock and the optional offline screen. Avoid general internet access on the Echo itself. The Mac or a separate Muse host handles the connection to Muse.

Use Control-C on the Mac to stop both listeners. The host is a personal prototype. Do not publish it or forward its port to the internet.

## Data handling

The browser asks for audio only after a tap. Voice input transmits up to 20 seconds of mono PCM to the host for local English transcription. Temporary audio files are removed after processing. **Test mic** measures the level in the browser without sending audio. The webpage uses no external scripts or fonts, and the server keeps no prompt log. The page retains recent turns in memory. Explicit clipboard copies, the host operating system, browser history and any messages sent to Muse have independent lifetimes. [Amazon’s Silk FAQ](https://digprjsurvey.amazon.com/csad/help/node/200775270) describes browser data collection. Use nonsensitive sample prompts for device testing.

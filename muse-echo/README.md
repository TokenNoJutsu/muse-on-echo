# Muse on the Echo Show 5

An Android app that turns an unlocked Echo Show 5 (2nd generation, `cronos`, LineageOS 18.1) into a kitchen or bedside display for a personal Muse. It is the Echo's home screen. It needs Wi-Fi, but no Mac and no cable.

Pictures are on the [front page](../README.md). The [setup guide](../docs/SETUP.md) starts from an Echo that still runs Alexa, and [How it works](../docs/HOW-IT-WORKS.md) explains the link to Muse.

**Status, December 29, 2026:** installed, paired and running on the Echo. A person speaking to it in the room has not been tested. All voice tests so far used synthetic speech fed into the app.

## What it does

- **Home.** A big clock on a sky that follows the sun and the weather outside, and a black island at the top with the one thing that matters now: something to take, the next event, or a problem. Tap the island to open it, tap the clock to talk. A running timer takes the place of the date.
- **Today and Spaces.** One swipe to the left shows the weather, timers and the week's events, the next one the checklists and short cards from other Spaces. After 30 seconds without a touch the clock comes back.
- **"Hey Muse".** The Echo listens for these words by itself, without the internet. The question can follow in the same breath. The first sound of the answer comes after about three seconds. The island grows with Muse's words and the edge of the screen glows with the voice. Saying the words again interrupts, and a touch ends the conversation.
- **Checklists.** Tapping an item, or "Mark taken" in the island, asks Muse to record it in the Space. The check mark appears only when Muse confirms it for that day. Until then the item says "Saving…", and after 150 seconds "Not saved". Taking a check mark away needs a second tap. At midnight the old list stops counting.
- **Timers and alarms.** Muse sets them, and they ring on the Echo even without internet. A touch or "Hey Muse" stops them. They ring at 40 percent volume or more.
- **Night.** Between 22:00 and 06:00, after half a minute in a dark room, only a dim clock is left. The first touch wakes the screen and does nothing else. "Dark" means below 1.5 lux, so a single lamp can be enough to keep the dashboard on.

The button on top cuts the microphone in hardware. The island says so.

## Where the data comes from

The Echo cannot read a calendar or a Space. It registers with Muse as a device with a few commands (`dashboard.calendar`, `dashboard.checklist`, `dashboard.card`, `timer.set`, `screen.show` and others, listed with their rules in `Guide.java` and `Commands.java`), and Muse sends it what to show.

- The Echo asks for fresh data about once an hour from 06:00 to 23:00, after a conversation, and when the time of the last update is tapped. The request goes to a side chat of its own and says that nothing may be changed.
- Conversations by voice join the **main** Muse conversation. Anything Muse says there can be heard in the room.
- The weather comes from open-meteo.com, without a key. For the place, the app asks ipapi.co for the rough location of the Echo's internet address, about once a week.
- The app records nothing. The last dashboard is kept in the app's private storage on the Echo.

## Build, test, install

```sh
./test.sh
./build.sh
./install.sh
```

`test.sh` runs the desktop tests in about 25 seconds, `build.sh` makes `build/muse-echo.apk`, and `install.sh` puts it on the Echo and keeps the pairing. The first time, use `./install.sh --token`, which also asks for your Muse SDK token. `install.ps1` is meant to do the same on Windows. This project was made on a Mac, and Windows is not fully tested: see [Windows](../docs/WINDOWS.md). `package.sh` makes the ready-made download out of a finished build.

The build needs the Android SDK and JDK 21. It signs with `~/Workspace/echo-show5-kit/muse-for-echoshow/debug.keystore`, or the file named in `MUSE_KEYSTORE`. [Step 6 of the setup guide](../docs/SETUP.md#6-get-the-app) shows how to make one. **Keep that key.** With another key the app has to be removed first, which loses the pairing.

`PREVIEW=1 ./build.sh` adds a screen with made-up data for looking at the design. Use it for touch tests, never the real screen: a tap there tells Muse that the item was done. Install the normal build again afterwards.

The skies and the glow in `assets/sky` were drawn for this app. The code of the screen: `DashView.java` (what is shown, movement, touch), `Pen.java` (letters and shapes), `Sky.java`.

The first design, a dashboard with everything on one screen, is kept in [`concepts/first-home-screen`](../concepts/first-home-screen).

## Good to know

- **Wi-Fi repair.** The Echo's radio sometimes stays joined while packets crawl or vanish. `WifiHeal.java` checks the router twice a minute and joins again when needed, never during a conversation. It also asks for the network when the Echo has dropped off it. What it did is in `files/wifi-heal.log`.
- **Clock.** The Echo has no clock battery. After a power cut the app waits for the right time before it asks Muse for a day.
- **Target SDK 28** is deliberate. From 29 on, Android ignores an app's request to join Wi-Fi again.
- **One connection.** Muse offers a voice conversation only the commands of the device registered on that same connection. `GadgetLink.java` therefore registers on the voice connection.
- **Screen lock.** With a lock set, the Echo waits at the lock screen after a restart. Settings → Security → Screen lock → None avoids that.

The app is based on [muse-for-echoshow](https://github.com/maharjannickesh/muse-for-echoshow), which ported the protocol, encryption and voice code from Meta's [Muse Gadget SDK](https://github.com/meta/muse-gadget-sdk). See [NOTICE](NOTICE).

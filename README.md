# Muse on Echo

Turns a 2021 Amazon Echo Show 5 into a calm bedside or kitchen display for [Muse](https://github.com/meta/muse-gadget-sdk). It shows a big clock, the one thing that matters right now, and answers to "Hey Muse".

![Marking a medicine as taken, swiping through Today and Spaces, then asking Muse about the day](docs/media/demo.gif)

<sub>All pictures on this page were taken on the Echo in a preview mode. Every name, appointment, medicine and answer in them is made up.</sub>

> [!NOTE]
> This is a hobby project. It is not made, endorsed or supported by Amazon or Meta. It runs on exactly one Echo so far, and it was made on a Mac. **Windows is not fully tested.**

## What it does

| ![Clock with an island saying that the morning meds are due](docs/media/home.jpg) | ![The opened island with a Mark taken button](docs/media/open.jpg) |
| --- | --- |
| **One thing at a time.** The black island at the top shows what is due, the next event, or a problem. | **Checklists you can tap.** It says "Taken" only when Muse confirms it. |
| ![Muse answering, with a colored glow around the screen](docs/media/talk.jpg) | ![Today: weather, two timers and the calendar](docs/media/today.jpg) |
| **"Hey Muse".** The island grows with the answer, and the edge of the screen glows with the voice. | **Today.** One swipe away: weather, timers and the week's events. |
| ![Spaces: a checklist and two cards](docs/media/spaces.jpg) | ![A finished timer with a large Stop button](docs/media/ring.jpg) |
| **Spaces.** One more swipe: checklists and short cards from your Spaces in Muse. | **Timers and alarms.** They ring on the Echo, even without internet. |

The sky follows the sun and the weather outside, and at night only a dim clock is left:

| Dawn | Rain | Evening | Clear night | Dark room |
| --- | --- | --- | --- | --- |
| ![Dawn sky](docs/media/dawn.jpg) | ![Rainy sky](docs/media/rain.jpg) | ![Evening sky with a running timer](docs/media/timer.jpg) | ![Night sky with stars](docs/media/stars.jpg) | ![Dim gray clock on black](docs/media/night.jpg) |

## What you need

- An **Echo Show 5, 2nd generation (2021)**, codename `cronos`. No other model works.
- A computer. Everything here was done on a **Mac** with an Apple chip. **Windows** should work too, but it is not fully tested: see [Windows](docs/WINDOWS.md) before you decide.
- A micro-USB cable that carries data, and the Echo's own power supply.
- The **Muse app** on your phone, and your own free [SDK token](https://gadgets.muse.ai/settings/sdk-tokens). It is personal and for [non-commercial use](https://gadgets.muse.ai/sdk-terms), so don't share it.
- Some comfort with the Terminal.

> [!WARNING]
> The Echo has to be unlocked first, which **can break it for good**. This model has no known way back from a failed unlock. Alexa and everything stored on the Echo are erased. Only do this with an Echo you own and could live without.

## Get started

**[The setup guide](docs/SETUP.md)** goes through every step, from an Echo that still runs Alexa to one that answers "Hey Muse":

1. Check that your Echo can be unlocked. This changes nothing on it.
2. Unlock it, copy the original software to your computer, and install LineageOS.
3. Download this app, or build it yourself, and install it.
4. Pair it in the Muse app, and tell Muse what to show.

**Already running LineageOS 18.1?** The [top of the guide](docs/SETUP.md) has a shortcut. With `adb` installed, it comes down to unzipping `muse-on-echo-app` from the [latest release](https://github.com/TokenNoJutsu/muse-on-echo/releases/latest) and running this in its folder:

```sh
bash install.sh --token
```

On Windows it is `powershell -ExecutionPolicy Bypass -File install.ps1 -Token`.

## Everyday use

| Do this | To get this |
| --- | --- |
| Say "Hey Muse", or tap the clock | Talk to Muse. The question can follow in the same breath |
| Tap the island | Open it, and mark the item as taken or done |
| Swipe to Spaces and tap the checked item twice | Take a check mark back. Right after marking it, **Undo** in the island does the same |
| Swipe left | Today, then Spaces. The clock returns after 30 seconds |
| Say "set a timer for ten minutes" | A countdown under the clock |
| Touch the screen or say "Hey Muse" while it rings | Stop the timer |
| Press the button on top | Cut the microphone in hardware |

## How it works

```mermaid
flowchart LR
    You([You]) -- "voice and touch" --> Echo["Echo Show 5<br>LineageOS + this app"]
    Echo <-- "one encrypted connection" --> Muse["Muse"]
    Muse --- Data[("Your calendar<br>and Spaces")]
    Web["Open-Meteo<br>weather"] --> Echo
```

The Echo can't read your calendar or Spaces. It offers Muse a handful of commands, such as "show these events" or "set a timer", and Muse sends it what to show. The wake word is recognized on the Echo itself. [How it works](docs/HOW-IT-WORKS.md) covers the commands, what leaves the Echo, and the source code.

## Good to know first

- **Anyone in the room can read the screen and talk to your Muse.** Voice conversations join your main Muse chat.
- **It is not a medical device.** The checklist is a copy of what Muse has recorded. It can be late or wrong, so don't rely on it for medicine that matters.
- **Don't make it your only alarm clock.** Alarms have not been tested overnight, and after a power cut the Echo needs the internet to know the time.
- **Not everything is tested.** Nobody has spoken to the current version in a room yet; voice was tested with computer speech on the version before. Marking an item in a live Space has not been tried either. [The test notes](docs/TESTING.md) list what was checked and what wasn't.

## What's in here

| Folder | What it is |
| --- | --- |
| [`muse-echo/`](muse-echo/README.md) | The app: plain Java and one ready-made wake word library, with 15 desktop test programs |
| [`device/`](docs/DEVICE.md#scripts) | Scripts for the unlock, the backup, LineageOS and the top button |
| [`docs/`](docs) | Setup guide, Windows, how it works, troubleshooting, device and test notes |
| [`concepts/`](concepts/README.md) | The designs that led to this screen, rejected ones included |
| [`archive/voice-desk/`](archive/voice-desk/README.md) | An earlier version that ran on a Mac. Retired |

Something not working? See [Troubleshooting](docs/TROUBLESHOOTING.md).

## Credits

- [muse-for-echoshow](https://github.com/maharjannickesh/muse-for-echoshow) by maharjannickesh is the base of this app: pairing, encryption, voice and the wake word library.
- [Muse Gadget SDK](https://github.com/meta/muse-gadget-sdk) by Meta is where that protocol and the "Hey Muse" detector come from.
- [amonet for cronos](https://xdaforums.com/t/unlock-root-twrp-unbrick-amazon-echo-show-5-2nd-gen-2021-cronos.4772596/) by Rortiz2 is the unlock, and [firebreak](https://github.com/bboe/firebreak) by bboe runs it from a Mac.
- [LineageOS 18.1 for cronos](https://xdaforums.com/t/rom-unofficial-11-cronos-lineageos-18-1-for-the-amazon-echo-show-5-2021.4772598/) is an unofficial build from [amazon-oss](https://github.com/amazon-oss/releases).
- Weather by [Open-Meteo.com](https://open-meteo.com) (CC BY 4.0). Letters in [Inter](https://github.com/rsms/inter) (SIL Open Font License).

## License

[Apache License 2.0](LICENSE): you can use, change and share this project, also commercially, as long as you pass on the license and the credits in [NOTICE](NOTICE) and say what you changed. It comes without any warranty. The parts taken from other projects are listed in the app's own [NOTICE](muse-echo/NOTICE), and the fonts keep the license that lies next to them.

Muse, Meta, Amazon, Echo and Alexa are trademarks of their owners.

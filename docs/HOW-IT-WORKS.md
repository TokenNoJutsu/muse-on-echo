# How it works

The Echo can't read your calendar or your Spaces. It registers with Muse as a device that understands a few commands, and Muse sends it what to show. Everything on the screen is a copy; Muse has the original.

```mermaid
sequenceDiagram
    participant You
    participant Echo
    participant Muse
    Echo->>Muse: Please refresh what the screen shows
    Muse->>Echo: dashboard.calendar, dashboard.checklist, dashboard.card
    Muse->>Echo: dashboard.refreshed
    You->>Echo: tap "Mark taken"
    Note over Echo: shows "Saving…"
    Echo->>Muse: This item is done for today
    Muse->>Echo: dashboard.checklist with the item done
    Note over Echo: shows "Taken 8:10 am"
```

## When the Echo asks for news

About once an hour from 6 am to 11 pm, after a conversation, and when you tap the time of the last update. The request goes to a side chat of its own and tells Muse to look things up without changing anything. The full text is in [`Refresher.java`](../muse-echo/src/com/musenative/app/Refresher.java).

## What Muse can do on the Echo

| Command | What it does |
| --- | --- |
| `dashboard.calendar` | Shows the events of today and the next six days |
| `dashboard.checklist` | Shows a checklist for today, such as medicine |
| `dashboard.card` | Shows a short text from another Space |
| `dashboard.remove` | Takes a checklist or card off the screen |
| `dashboard.refreshed` | Says that a refresh is complete, and what could not be reached |
| `dashboard.get` | Tells Muse what the screen shows now |
| `screen.show` | Shows one full-screen answer for a while, such as a recipe |
| `timer.set`, `timer.list`, `timer.cancel` | Timers and alarms that ring on the Echo |
| `volume.set` | Changes the volume |
| `device.guide`, `device.health` | Explains the screen to Muse, and says whether the app is running |

Muse reads [`Guide.java`](../muse-echo/src/com/musenative/app/Guide.java) to learn how to use the screen well. The exact rules for each command are in [`Commands.java`](../muse-echo/src/com/musenative/app/Commands.java).

`screen.show` looks like this:

![A full-screen answer](media/panel.jpg)

## Why a check mark can be trusted a little more

You might look at this screen to decide whether you already took something, so the app is careful with it:

- **"Taken" appears only when Muse confirms it** for that very day. Until then the item says "Saving…", and after 150 seconds "Not saved".
- **Taking a check mark back needs a second tap**, and so does canceling a timer.
- **Touches are ignored for a moment** when something on the screen has just moved, so a tap can't land on another item.
- **At midnight** yesterday's check marks stop counting.

![The island after Muse confirmed the item](media/taken.jpg)

<sub>The data in the pictures on this page is made up.</sub>

It is still a copy of a record that a person and an AI keep. Don't rely on it for medicine that matters.

## What leaves the Echo

This is what the app sends. LineageOS itself also goes online, for example to set the clock.

| Goes to | What | When |
| --- | --- | --- |
| Muse (Meta) | The SDK token, to renew its access. Your voice, checklist taps, requests for fresh data, the Echo's model and time zone. Also what the screen shows and your timers, when Muse asks | Voice only during a conversation |
| ipapi.co | A request that shows your internet address, to find the rough location for the weather | About once a week, more often while it gets no answer |
| Your phone, over Bluetooth | The SDK token and the name of the Echo's Wi-Fi, encrypted | Only while pairing |
| open-meteo.com | That location, rounded to about a kilometer | For each weather update |

- **The wake word is recognized on the Echo.** Sound goes to Muse only after the Echo hears "Hey Muse" or you tap the clock. It can mishear, and then it sends what is said in the room until seven seconds have been quiet. The button on top cuts the microphone.
- **The app doesn't save recordings.** What Meta keeps is up to Meta and your settings in Muse.
- **Voice conversations join your main Muse chat**, and anything Muse says there can be heard in the room.
- **On the Echo itself** are the pairing, the SDK token, the last dashboard, the timers and the rough location, all in the app's private storage.

## The source

Plain Java for Android 11 without Gradle, plus one ready-made library for the wake word: [`build.sh`](../muse-echo/build.sh) calls the Android tools directly. Everything is under [`muse-echo/src/com/musenative/`](../muse-echo/src/com/musenative).

| Where | What it does |
| --- | --- |
| `app/DashView`, `Pen`, `Sky` | The screen: what is shown, movement, touch, letters and shapes, the sky |
| `app/Board` | The events, checklists and cards, and the rules for check marks |
| `app/Core`, `MainActivity` | Ties it together: light, buttons, starting and stopping |
| `app/Commands`, `Guide`, `Refresher` | What Muse can do, how it learns that, and when the Echo asks |
| `app/MuseEngine`, `GadgetLink`, `AudioIo`, `MetaWake` | Conversations, the link to Muse, sound and the wake word |
| `app/Timers`, `Chime`, `Weather`, `WifiHeal` | Timers, their sound, the weather, and repairing the Wi-Fi |
| `voice`, `noise`, `crypto`, `pairing`, `store` | The Muse protocol, from [muse-for-echoshow](https://github.com/maharjannickesh/muse-for-echoshow) and Meta's SDK |

The "Hey Muse" detector in `native/` is a ready-made file from muse-for-echoshow. [`wakeword/`](../muse-echo/wakeword) has the scripts to build it from Meta's SDK. That build has not been repeated here.

## Changing the design

You can try out the screen without Muse and without real data. This build adds a second screen filled with made-up entries:

```sh
cd muse-echo
export MUSE_KEYSTORE=~/muse-echo.keystore
PREVIEW=1 ./build.sh && ./install.sh
adb shell am start -n com.musenative.app/.PreviewActivity --es at 08:10 --es what day
adb shell am start -n com.musenative.app/.PreviewActivity --es at 10:08 --es what talk
```

`what` picks a situation, and `at` the time of day. The full list is at the top of [`PreviewActivity.java`](../muse-echo/preview/com/musenative/app/PreviewActivity.java). Use it for every touch test: a tap on the real screen tells Muse that you really took something. Run `./build.sh && ./install.sh` afterwards to get the normal app back.

Good places to start:

- **Night hours and light:** `syncLight` in `MainActivity.java`
- **Colors and sizes:** `DashView.java`
- **Sky pictures:** `assets/sky`, one for each time of day and kind of weather
- **A new command for Muse:** `Commands.java`, and a sentence about it in `Guide.java`

Run `./test.sh` after a change. It needs no Echo and no network.

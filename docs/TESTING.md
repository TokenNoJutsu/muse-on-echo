# What was checked

Muse on the Echo Show 5, December 29 and 30, 2026. On the Echo itself unless noted. "Synthetic" means computer speech fed into the app in place of the microphone.

| Check | Result |
| --- | --- |
| Desktop tests, 15 programs | Passed |
| Touch, 16 cases with made-up data, first home screen | Passed |
| New home screen (3.0), about 30 states photographed with made-up data | Passed |
| New home screen, marking and undoing with two medicines due, on the Echo | Passed after a fix. The second touch of an undo could reach the other medicine when its row had left the island |
| New home screen, rarer orders of touches, simulated on the Mac with the real code | Passed after the same round of fixes |
| New home screen, final app: starts, links to Muse, microphone open for the wake word | Passed |
| **New home screen, a real conversation with Muse** | **Not tested.** The voice rows below are from the version before |
| Synthetic "Hey Muse" with a calendar question in one breath | Passed. First sound after 3.1 seconds, full answer, ended by itself |
| Synthetic one-minute timer, volume turned to zero | Passed. Set 4.5 seconds after the wake word, rang after one minute, one touch stopped it, volume went back |
| Ending a conversation right after it connects | Passed |
| Internet lost during a conversation | Passed after a fix. It ends by itself after 19 seconds, linked again 2.4 seconds after the internet returns |
| Wi-Fi joined but dead, all traffic blocked | Passed after a fix. Noticed after 27 seconds, linked to Muse 19 seconds after traffic could flow |
| Dropped off the Wi-Fi with Android refusing to go back | Passed after a fix. Asked for the network after 90 seconds, linked 8 seconds later |
| Wrong date, as after a power cut | Passed. Shows "Setting the clock" and repairs itself in about 18 seconds |
| Night view | Passed on the real screen with a test build that counted the lamp-lit room as dark. Not watched through a real night |
| Updating the app | Passed. The pairing is kept |
| `install.sh`, updating the paired Echo | Passed |
| `install.sh --token`, wrong device, wrong key, no device | Passed against a pretended Echo. Not tried on a real one |
| Windows: `install.ps1` updating the paired Echo from Windows 11, PowerShell 5.1, with the real `adb` | Passed, over the network through a Mac. Not tried over a USB cable |
| Windows: `install.ps1` and `top-button.ps1`, 14 cases such as handing over a token, no device, two devices, wrong device, wrong key | Passed against a pretended Echo |
| **Windows: unlocking, backup and LineageOS** | **Not tested** |
| Building from a fresh copy with a new key, as in the setup guide | Passed |
| **The whole setup guide on a second Echo** | **Not tested** |
| **A person speaking to it in the room** | **Not tested** |
| Marking an item in a live Space, by touch or voice | Not tested |
| Running for more than a few hours | Not tested |

The tests put five synthetic questions into the main Muse conversation.

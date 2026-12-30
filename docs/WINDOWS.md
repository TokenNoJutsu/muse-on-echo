# Windows

> [!WARNING]
> **This project was done on a Mac. Windows is not fully tested.** Nobody has gone through these steps from start to end on Windows, and nobody here has unlocked an Echo Show 5 from Windows. A failed unlock can break the Echo for good. If you can borrow a Mac, use it for steps 1 to 4 of the [setup guide](SETUP.md).

| Step | State on Windows |
| --- | --- |
| Unlock, backup | firebreak, the unlock tool, supports Windows. Its author tested it there with other Echo models. For the Echo Show 5 (2nd generation) its notes only mention a Mac |
| LineageOS | The same commands as on the Mac, typed by hand. Not tried |
| Installing the app | `install.ps1` ran on Windows 11 with Google's `adb` and updated a paired Echo. That went over the network, not over a USB cable. Handing over a token and `top-button.ps1` were only tried against a pretended Echo |
| Pairing, everyday use | Needs only the phone and the Echo |

This page replaces the commands of the [setup guide](SETUP.md). **Read the matching step there first**, with all of its warnings. The list of reasons to stop at the top of the guide counts here too.

**Already on LineageOS 18.1 with USB debugging and Rooted debugging on?** Run `winget install Google.PlatformTools`, then go to [Get the app](#get-the-app).

## 1. Get the tools

You need a PC with an Intel or AMD processor. The drivers don't exist for Windows on ARM. Run `winver` to see your Windows version: one of the drivers, UsbDk, is reported broken on Windows 11 25H2. According to firebreak's source this Echo doesn't use it, but nobody has tried. On 25H2 or newer, a Mac is the careful choice.

1. Turn off sleep in the Windows power settings until you're done, and plug in a laptop.
2. Open **PowerShell as administrator** and use it for steps 1 to 4. firebreak has only been tested that way.
3. Open the [Windows part of firebreak's instructions](https://github.com/bboe/firebreak#windows) and run **only its first block**, the one that starts with `winget install`. It installs `adb`, `fastboot`, `uv` and the USB drivers.

> [!CAUTION]
> **Don't run the command after that block, `firebreak@latest unlock`.** It starts the unlock right away and installs something else than this guide needs.

Open a **new** PowerShell window as administrator, then download LineageOS. The last line must say `True`:

```powershell
cd $HOME
curl.exe -LO https://github.com/amazon-oss/releases/releases/download/lineage-18.1-cronos-v0.6/lineage-18.1-20261101-UNOFFICIAL-cronos.zip
(Get-FileHash $HOME\lineage-18.1-20261101-UNOFFICIAL-cronos.zip).Hash -eq '45f5464ca6ec8b518a66d916de87d8865b73f03c77a487d21155cadcdfe9fa22'
```

## 2. Check your Echo

Unplug every other Android device. Bring the Echo into fastboot as in [step 2 of the guide](SETUP.md#2-check-your-echo), and connect it to a USB port on the PC itself, not to a hub. These commands only read:

```powershell
fastboot getvar product
fastboot getvar lk_build_desc
fastboot getvar unlock_status
```

Go on only if all three answers match:

| Asked for | Must be |
| --- | --- |
| `product` | `CRONOS` |
| `lk_build_desc` | `44072a3-20240709_162755` or `3c87b1c-20220128_013456` |
| `unlock_status` | `false` |

If it only says `< waiting for any device >`, press Control-C. The cable or the driver is the likely reason. The right driver is the one from firebreak's block (`tplink_winusb.inf`). Google's USB driver doesn't know this mode.

## 3. Unlock the Echo

**This is the step that can't be undone.** Read [step 3 of the guide](SETUP.md#3-unlock-the-echo) to the end first. It says what the Echo shows, when you can still stop, and what to do if it ends differently.

The Echo must still show **FASTBOOT mode**. If it was restarted or unplugged since step 2, do step 2 again.

```powershell
uvx --managed-python firebreak@2.0.1 twrp --no-update-check --verbose
```

- It asks whether to unlock the **Echo Show 5 (2nd Generation)**. Answer `yes` only if it names exactly that model, and `no` to any other question.
- After `yes` it downloads the unlock, 44 MB. If a browser opens, let it download. An error during the download means that nothing was written.
- It prints every command it runs. Long lines like `powershell … -EncodedCommand …` are normal: that is how it looks for the Echo. **After the countdown on the Echo, never interrupt it, whatever the window shows.**
- It worked when it says `The Echo Show 5 (2nd Generation) is in TWRP`.

| What happens | What to do |
| --- | --- |
| It asks the same question a second time | The first try started and failed. Answer `no`. It then says `Nothing was written`, but that is only about the second question. Leave the Echo on, don't restart it, don't run the command again, and ask in the [XDA thread](https://xdaforums.com/t/unlock-root-twrp-unbrick-amazon-echo-show-5-2nd-gen-2021-cronos.4772596/) |
| The Echo shows TWRP, but firebreak keeps waiting | The unlock is done, and only the connection is missing. Press Control-C and leave the Echo in TWRP. Ignore any advice about `firebreak short`. Try another USB port, and look for a device without a driver in the Device Manager |
| Anything else | The table in [step 3 of the guide](SETUP.md#3-unlock-the-echo) |

Windows writes no log. Leave the window open, and copy its text if something goes wrong. Take out the serial number before you post it. Don't send the output into a file, and never add `--force`.

## 4. Back up, then install LineageOS

The Echo must show TWRP. Ask Windows whether it sees that too:

```powershell
adb devices
adb shell getprop ro.product.device
```

The first must list exactly one device and call it `recovery`. The second must say `cronos`. If not, stop here and look at the table above.

Now copy the original software. Have about 10 GB free, and keep the folder private, because it holds your Echo's identifiers:

```powershell
uvx --managed-python firebreak@2.0.1 backup --no-update-check --verbose $HOME\echo-show5-backup
```

It asks nothing. **If it asks whether to unlock, answer `no` and stop**, because the Echo is not in TWRP then. It worked when it says that the eMMC `is backed up`. If it stops, run it again with a new folder name.

The next commands **erase the Echo**. Before the first one, make sure once more that this says `True`:

```powershell
(Get-FileHash $HOME\lineage-18.1-20261101-UNOFFICIAL-cronos.zip).Hash -eq '45f5464ca6ec8b518a66d916de87d8865b73f03c77a487d21155cadcdfe9fa22'
```

Then run these **one at a time**. Each of the first four ends with `Done processing script file`. TWRP also says `You may need to reboot recovery`. That is normal, and you should not restart:

```powershell
adb shell twrp format data
adb shell twrp wipe cache
adb shell twrp wipe dalvik
adb shell twrp wipe system
adb shell twrp sideload
```

Repeat `adb devices` until it says `sideload`. Then send LineageOS. A transfer that ends at about 47 percent is normal:

```powershell
adb sideload $HOME\lineage-18.1-20261101-UNOFFICIAL-cronos.zip
```

Repeat `adb devices` until it says `recovery`, then ask whether it worked:

```powershell
adb shell "grep 'Updater process ended with' /tmp/recovery.log"
```

**Go on only if the last line ends with `RC=0`.** If it doesn't, stay in TWRP and start again with the first `format`. If it does, format once more:

```powershell
adb shell twrp format data
```

Only when that ended with `Done processing script file` too:

```powershell
adb reboot
```

If `sideload` doesn't appear within a minute, or `recovery` within three minutes after the transfer, **don't restart the Echo**. It has no system at that point, but TWRP still works. A Mac can go on from there with [step 4 of the guide](SETUP.md#4-back-up-then-install-lineageos).

## 5. First start

Do the four points in [step 5 of the guide](SETUP.md#5-first-start). If `adb devices` stays empty although USB debugging is on, install [Google's USB driver](https://developer.android.com/studio/run/win-usb).

### Get the app

You don't have to build anything. A normal PowerShell window is enough from here on.

1. Download `muse-on-echo-app-3.0.zip` from the [latest release](https://github.com/TokenNoJutsu/muse-on-echo/releases/latest). `Source code (zip)` on the same page is not the app.
2. Right-click it and choose **Extract All**.
3. Open the new folder until you see `install.ps1`. Right-click an empty spot there and choose **Open in Terminal**.

First make the button on top only a microphone switch. The Echo restarts:

```powershell
powershell -ExecutionPolicy Bypass -File top-button.ps1
```

`-Undo` at the end of that line reverses it. `-ExecutionPolicy Bypass` allows this one script, because Windows normally blocks scripts that aren't signed.

## 6. Install the app

Get your own token as described in [step 7 of the guide](SETUP.md#7-install-and-pair). Then, in the same window:

```powershell
powershell -ExecutionPolicy Bypass -File install.ps1 -Token
```

From here on nothing is different on Windows. Go on in [step 7](SETUP.md#7-install-and-pair) where the Echo shows its name.

To update later, download the new release and run `install.ps1` without `-Token`. The pairing is kept.

## Building the app on Windows

Not supported so far. `build.sh` and `test.sh` are written for a Mac.

## Tell us how it went

If you tried this on Windows, please open an issue and say which step worked or didn't, and on which Windows version. Leave out serial numbers, network names and your token.

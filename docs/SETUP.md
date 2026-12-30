# Setup guide

From an Echo Show 5 that still runs Alexa to one that answers "Hey Muse". Steps 1 to 5 replace the Echo's system. Steps 6 to 9 are the app.

> [!IMPORTANT]
> **All of this was done on a Mac. Windows is not fully tested.** If you want to try it there, [Windows](WINDOWS.md) has the commands and says what was and wasn't checked. Read each step here first anyway.

**Already on LineageOS 18.1, with USB debugging and Rooted debugging on?** Run `brew install --cask android-platform-tools`, download the app as in [step 6](#6-get-the-app), run `bash top-button.sh` in its folder, and go on with [step 7](#7-install-and-pair).

> [!CAUTION]
> Step 3 rewrites the Echo's bootloader. If that goes wrong, the Echo can be dead for good: this model has no known way back from a failed unlock. Steps 3 and 4 also erase Alexa and everything stored on the Echo.
>
> This guide is a record of **one** successful run, on December 29, 2026, on a Mac with an Apple chip. The [unlock thread on XDA](https://xdaforums.com/t/unlock-root-twrp-unbrick-amazon-echo-show-5-2nd-gen-2021-cronos.4772596/) is the authority. Read its first post before you start, and if it says something else, follow the thread.

**Stop, and don't work around it, if:**

- your Echo isn't the 2nd generation from 2021
- the check in step 2 doesn't end with `VERDICT unlockable`
- a script stops, or prints something this guide doesn't mention
- you couldn't live with losing the Echo

## 1. Get the tools

With [Homebrew](https://brew.sh) on a Mac:

```sh
brew install --cask android-platform-tools
brew install uv libusb

git clone https://github.com/TokenNoJutsu/muse-on-echo.git
cd muse-on-echo
```

- The repo is private for now. If `git clone` is refused, accept the invitation on GitHub, run `brew install gh && gh auth login`, and try again.
- Run `which timeout`. If it says `not found`, run `brew install coreutils`. Without it, step 2 never finds the Echo and doesn't say why.

The commands in steps 2 to 5 run from this `muse-on-echo` folder.

For steps 3 and 4, put two downloads where the scripts look for them. The last command must say `OK` twice:

```sh
mkdir -p ~/Workspace/echo-show5-kit
cd ~/Workspace/echo-show5-kit
curl -LO https://files.pythonhosted.org/packages/89/b4/370cf79f50d15183446c7717d6aefc447c633412be4a9f984bdef6eb7e2f/firebreak-2.0.1-py3-none-any.whl
curl -LO https://github.com/amazon-oss/releases/releases/download/lineage-18.1-cronos-v0.6/lineage-18.1-20261101-UNOFFICIAL-cronos.zip
shasum -a 256 -c <<'EOF'
832b26c1b0940f4067d5ae3cb5216df42e4507a1e35fde08557c2f359c1954c7  firebreak-2.0.1-py3-none-any.whl
45f5464ca6ec8b518a66d916de87d8865b73f03c77a487d21155cadcdfe9fa22  lineage-18.1-20261101-UNOFFICIAL-cronos.zip
EOF
cd -
```

[firebreak](https://github.com/bboe/firebreak) runs the published unlock, amonet-cronos, and downloads that by itself. The LineageOS file is the [unofficial 18.1 build for cronos](https://xdaforums.com/t/rom-unofficial-11-cronos-lineageos-18-1-for-the-amazon-echo-show-5-2021.4772598/). The scripts accept exactly these two files, because they are the ones that were tried.

## 2. Check your Echo

You need the **Echo Show 5, 2nd generation (2021)**. Its codename is `cronos`, and the script below reads that from the Echo itself.

Whether it can be unlocked depends on the bootloader that came with its Fire OS version. According to [firebreak's list](https://github.com/bboe/firebreak/blob/main/docs/devices.md#cronos), version 8848 is patched. Version 5411 and all others from 6208 to 8892 are not. Amazon can send a patched version at any time, so **keep the Echo off the Wi-Fi until it is unlocked**.

1. Unplug the Echo's USB cable and its power.
2. Hold **all three buttons on top** and plug the power back in. Let go when the screen shows **FASTBOOT mode**.
3. Connect the Echo to the Mac with a micro-USB cable. Leave the power connected.
4. Run the check. It only reads:

```sh
export ECHO_LOG=~/echo-log.txt
./device/fastboot-probe.sh 300
```

The first line names the file that every step is written to. Repeat it when you open a new Terminal window.

Go on only if the check ends with `VERDICT unlockable`.

## 3. Unlock the Echo

**This is the step that can't be undone.** The Echo must still show **FASTBOOT mode**. If it doesn't, repeat step 2.

```sh
./device/unlock.sh I-HAVE-OWNER-GO-AHEAD
```

The long word is there so that nobody starts this by accident.

The script checks the bootloader once more, then starts the unlock. Watch the Echo, not the Terminal:

- A countdown of about 10 seconds appears. Pulling the **power** plug during the countdown stops the unlock. Unplugging USB does not.
- After the countdown, **never interrupt it**.

It took 47 seconds here. At the end the Echo shows TWRP, a recovery system, and the script prints `RESULT firebreak exit 0`.

That is the only outcome seen here. This table is based on the XDA thread and on how the tools work:

| The Echo shows | What to do |
| --- | --- |
| TWRP, but the script ended with an error | The unlock itself worked. Go on with step 4 |
| Only `USB Transferring` for more than a minute, and no countdown | Nothing has been written. The first few seconds always look like this. Press Control-C, take another cable or port, and start again at step 2 |
| FASTBOOT mode again, and the script says `RESULT asked twice, stopped` | The first try started and failed. Leave the Echo on, don't restart it, don't run the script again, and ask in the XDA thread |
| A progress bar with step numbers | It is being written. Leave the power and the cable alone |
| Anything else after the countdown | Don't restart the Echo and don't run the script again. Ask in the XDA thread, and have the log ready |

## 4. Back up, then install LineageOS

The Echo must show TWRP. To get back there after a restart, pull the power, hold **volume up**, and plug the power back in.

Copy the Echo's software and data to your Mac first. This took 10 minutes and 1.6 GB:

```sh
./device/install-os.sh backup ~/echo-show5-backup
```

It ends with `backup checked`. Yours can be larger. If it stops, run it again with a new folder name, and use that name in the install command below too. Keep the folder private, because it holds your Echo's identifiers.

This is a safety copy, not a way back to Alexa: on this model firebreak puts back only the user data from it. [Going back](#going-back-to-alexa) works differently.

Then erase Fire OS and install LineageOS. The script checks the backup and the download first:

```sh
./device/install-os.sh install ~/echo-show5-backup I-HAVE-OWNER-GO-AHEAD
```

This took about two and a half minutes, and the Terminal is quiet for most of it. A transfer that ends at about 47 percent is normal. It worked when the script says `installer reported RC=0` and then `restarting into LineageOS`. If it stops before that, get back to TWRP and run the same command again.

## 5. First start

The first start takes a few minutes and ends at a welcome screen. On the Echo:

1. Go through the setup and join your Wi-Fi.
2. Open **Settings → About** and tap **Build number** seven times.
3. Open **Settings → System → Developer options**. Turn on **USB debugging** and **Rooted debugging**.
4. Allow your Mac when the Echo asks.

`adb devices` should now list one device. Then fix the button on top. LineageOS treats it as the power button, so muting the microphone would also turn the screen off:

```sh
./device/top-button.sh
```

The Echo restarts. `./device/top-button.sh --undo` reverses this.

## 6. Get the app

**The short way: download it.** Get `muse-on-echo-app-3.0.zip` from the [latest release](https://github.com/TokenNoJutsu/muse-on-echo/releases/latest). `Source code (zip)` on the same page is not the app. Double-click the file to unzip it, go to its folder, and continue with [step 7](#7-install-and-pair):

```sh
cd ~/Downloads/muse-on-echo-app-3.0
```

Stay with one way: an app you build yourself can't update the downloaded one, or the other way round, without removing it and pairing again.

**The other way: build it.** This needs Java and Android's build tools. Answer `y` if `sdkmanager` asks about licenses:

```sh
brew install --cask android-commandlinetools
brew install openjdk@21
export JAVA_HOME="$(brew --prefix openjdk@21)/libexec/openjdk.jdk/Contents/Home"
sdkmanager "platforms;android-30" "build-tools;37.0.0"
```

Android accepts an update only if it is signed with the same key as the installed app. Make your own key once:

```sh
"$(brew --prefix openjdk@21)/bin/keytool" -genkeypair -keystore ~/muse-echo.keystore -alias muse \
    -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=muse-echo"
```

**Back up `~/muse-echo.keystore`.** Without it you would have to remove the app to update it, and pair again. The build script expects that password, so don't share the file.

```sh
cd muse-echo
export MUSE_KEYSTORE=~/muse-echo.keystore
./build.sh
```

This makes `build/muse-echo.apk`. `./test.sh` runs the 15 test programs if you want to be sure.

The scripts look for the tools where Homebrew puts them on a Mac with an Apple chip. On an Intel Mac, which has not been tried, set these first:

```sh
export ANDROID_HOME=/usr/local/share/android-commandlinetools
export JAVA_HOME_21=/usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
```

## 7. Install and pair

Read the [Gadget SDK Terms](https://gadgets.muse.ai/sdk-terms), then get a token at [gadgets.muse.ai](https://gadgets.muse.ai/settings/sdk-tokens). It starts with `mgst_`. Treat it like a password. Then, still in the folder with `install.sh`:

```sh
bash install.sh --token
```

The script installs the app, gives it the microphone and location permissions, makes it the home screen, and asks for the token without showing it. Android wants the location permission for Bluetooth pairing.

The Echo now shows a name like **MuseGadget1A2B3C**. In the Muse app on your phone:

1. Open **Settings → Devices → Developer mode** and turn on **Allow community devices**.
2. Go to **Settings → Devices → Add Device** and pick the name the Echo shows.
3. Muse warns that this is a community device. Continue, since it is yours.
4. Pick the network it shows. The Echo is already online, so it needs no password.

Do this right away. Pairing stays open for 10 minutes and takes the first phone that answers, which also receives your token. If somebody else's phone nearby was faster, revoke the token at [gadgets.muse.ai](https://gadgets.muse.ai/settings/sdk-tokens) and start again with a new one. After 10 minutes, tap the Echo's clock to open pairing again.

## 8. Tell Muse what to show

The Echo asks Muse for fresh data by itself, about once an hour during the day. It needs something to show, so tell Muse in its app, in your own words:

> Show my calendar for this week on my Echo Show.

> Make a Space that tracks my vitamins: one at 8 am and one at 8 pm, every day. Show it as a checklist on my Echo Show.

> Put my grocery list on the Echo Show as a card.

An item appears in the island when its time has come, so give checklist items a time. Then try your voice: **"Hey Muse, what's on my calendar?"** and **"Hey Muse, set a timer for one minute."**

## 9. Finish up

- **Getting to the settings.** Swipe down from the top edge two or three times in a row, then tap the gear at the bottom right. The home button brings the clock back.
- **Turn off debugging** under **Settings → System → Developer options** when you're done. While it is on, an approved computer has full access to the Echo.
- **Decide about the screen lock.** With a lock, the Echo waits at the lock screen after every restart. **Settings → Security → Screen lock → None** avoids that.
- **Anyone who can hold the Echo can get into it**, even with debugging off, because it is unlocked. Before you give it away, remove it in the Muse app, revoke the SDK token, and erase the Echo under **Settings → System → Reset options**.

## Updating the app

Turn USB debugging on again and connect the cable. If you downloaded the app, get the new release and run `bash install.sh` in its folder. If you built it:

```sh
git pull
cd muse-echo
export MUSE_KEYSTORE=~/muse-echo.keystore
./build.sh && ./install.sh
```

The pairing is kept.

## Going back to Alexa

[firebreak](https://github.com/bboe/firebreak)'s `stock` command erases the Echo and installs Amazon's software fresh.

> [!CAUTION]
> This rewrites the bootloader again, so the warning from step 3 applies: if it is interrupted, the Echo can be dead for good. If it stops part way, don't restart or unplug the Echo.

Its author [has done it on this model](https://github.com/bboe/firebreak/blob/main/docs/unlocking.md#its-stock-restore-1). It has not been tried here. The first post of the [XDA thread](https://xdaforums.com/t/unlock-root-twrp-unbrick-amazon-echo-show-5-2nd-gen-2021-cronos.4772596/) describes another way, through TWRP. Read both before you choose.

Stuck? See [Troubleshooting](TROUBLESHOOTING.md).

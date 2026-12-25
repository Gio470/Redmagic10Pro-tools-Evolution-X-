# Redmagic Tools

A root app for the **RedMagic 10 Pro (NX789J)**. It controls the fan, lights, shoulder triggers, Magic Key and
more, on **Evolution X** and on RedMagic OS.

<p align="center">
  <img src="Screenshots/3d-phone.webp" width="100%" alt="The app's 3D phone in its five finishes: Shadow, Moonlight, Lightspeed, Dusk and Golden Saga" />
</p>

<p align="center"><sub>The app's own 3D phone. Its fan and lights follow the real ones.</sub></p>

<p align="center">
  <b><a href="https://github.com/Gio470/Redmagic10Pro-tools-Evolution-X-/releases/latest">Download the latest version</a></b>
  &nbsp;·&nbsp; <a href="CHANGELOG.md">What's new</a>
</p>

## What you need

- A RedMagic 10 Pro (NX789J). On other phones, only Home and Settings work.
- Root access.
- LSPosed, only for the [LSPosed tweaks](#lsposed-tweaks).

The app changes hardware settings as root and is tested only on the RedMagic 10 Pro. Use it at your own risk.

## Install

1. Download the APK from the [latest release](https://github.com/Gio470/Redmagic10Pro-tools-Evolution-X-/releases/latest) and install it.
2. Open the app and follow the setup guide. Only root is required.

**Updating:** install the new version over the old one. Your settings stay. If you have a version older than 2.2.0,
uninstall it first, because the signing key changed. That deletes its settings.

**Uninstalling:** a small root script (`/data/adb/service.d/redmagic_tools.sh`) undoes most of the app's changes and
removes itself. You can switch it off in Settings > Backup and reset.

## Features

### Home

- **Your phone** in 3D, with its fan and lights as they are now. Pick its finish in Settings > 3D phone.
- **Labels** for the temperature, fan, Magic Key and lights. Set the fan and lights there, or tap a label to open
  its page.
- **Quick menu**: a round plus button for the lights, the fan, performance mode and Game Mode.
- **Processor and memory**: load, a graph, CPU clocks, RAM and swap.

### Cooling and performance

- **Fan**: on or off, speed 1 to 5, three presets (Quiet, Balanced, Turbo) or automatic by temperature. It can also
  turn on in games and while fast charging.
- **Performance mode**: Balanced, Performance, Extreme and Ultra, with a battery heat guard.
- **Charge separation**: runs the phone from the charger with the battery idle, in games or always.

### Lights

- **Fan, logo and trigger lights**: ready or custom colours, animations and brightness, shown live on the 3D phone.
- **Call lighting**: lights for incoming and connected calls. It can pause the fan.
- **Charging**: lights while plugged in.

### Gaming

- **Game Mode**: fan and light settings for the games you choose.
- **Game trigger mapping**: L and R press the screen where you want, per game, in portrait and landscape. Single
  touch, long press, rapid fire and drag aim. You place them in a floating menu over the game.
- **Crosshair**: an aim mark in eight shapes, over your games or every app. To find it, open a game in Game trigger
  mapping, tap Place or Edit, and pick Crosshair in the floating menu.

### Keys

- **Magic Key**: camera, Game Space, flashlight, vibrate, recorder, Performance mode or an app.
- **Triggers**: shoulder triggers as media and volume keys, with an option to work only after quick taps.
- **Haptics**: how strong a trigger press feels.

### Display and system

- **Ambient display**: tap to show, lift to show, and an always-on schedule.
- **Display density**: goes back by itself unless you confirm.
- **Optimization**: Cache Cleaner and GMS Optimizer.

### LSPosed tweaks

Turn on Redmagic Tools in LSPosed, then restart the phone.

| Tweak | What it does | Where |
| --- | --- | --- |
| Floating windows | Fixes and a limit for small windows | RedMagic OS only |
| GameAssist | Tweaks for the game space | RedMagic OS only |
| Volume Step Control | Changes the media volume by up to 10 levels per press | Any system |
| Launcher recents | Hides a launcher's card in recents | Any system |

On RedMagic OS they are in the RedMagic OS tab. On other systems the last two are in the Software tab.

If you have Redmagic Control Center, turn it off in LSPosed or uninstall it. Both apps change the same things.

### Notification and settings

- **One notification** for everything that runs in the background, with quick controls. Choose them, or keep it up
  all the time, in Settings > Quick controls.
- **Backup and reset**: save your settings to a file, restore them, or turn everything off at once.
- **Look and feel**: theme, colours, liquid glass, backgrounds, motion, sounds and vibration.

## Build it yourself

You need JDK 21 and the Android SDK, with platform 36, NDK 27.0.12077973 and CMake 3.22.1.

```sh
./gradlew :app:assemblePreview
```

The APK is in `app/build/outputs/apk/preview`. Without your own signing key it is signed with Android's public test
key, so it won't install over a downloaded release.

## Credits

- **[austineyoung2000/Redmagic-Control-Center](https://github.com/austineyoung2000/Redmagic-Control-Center)**: the original project this grew from.
- **[austineyoung2000/Redmagic-11-Toolbox](https://github.com/austineyoung2000/Redmagic-11-Toolbox)**: game trigger mapping profiles and their storage format, and the LED dimming method.
- **[devnotcc/android_device_nubia_nx789j](https://github.com/devnotcc/android_device_nubia_nx789j/tree/bka/NubiaParts)**: performance profiles, ambient display, charge separation and cooling policies (Apache 2.0; licence and notice ship in the APK).
- **[Gio470/FixRedMagicWindow](https://github.com/Gio470/FixRedMagicWindow)**: the floating window fixes, which it ported from [WooBoxForRedmagicOS](https://github.com/u9521/WooBoxForRedmagicOS) (both GPL-3.0).
- **[RohitKushvaha01/TaskManager](https://github.com/RohitKushvaha01/TaskManager)**: processor and memory readings.
- **[sameerasw/essentials](https://github.com/sameerasw/essentials)**: edge blur and the floating back bar.
- **[Rouyashiki/YukiSU](https://github.com/Rouyashiki/YukiSU)**: motion intensity presets.
- **[khanhnguyen9872/NubiaToolkit](https://github.com/khanhnguyen9872/NubiaToolkit)**: hardware node reference and the GameAssist tweaks (Apache 2.0).
- **[ReSukiSU/ReSukiSU](https://github.com/ReSukiSU/ReSukiSU)**: the key point slider and card style (GPL-3.0).
- **[fahrez182/AxManager](https://github.com/fahrez182/AxManager)**: the docked navigation bar (Apache 2.0).
- **[MorpheApp/morphe-manager](https://github.com/MorpheApp/morphe-manager) · [alesimula/Murine-launcher](https://github.com/alesimula/Murine-launcher) · [NPatch](https://github.com/7723mod/NPatch)**: UI patterns, background animations, the card drawer and the glass bottom bar.
- **[Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)**: Backdrop, the library that draws the glass (Apache 2.0).
- **[Rahkeen/MaterialGlass](https://github.com/Rahkeen/MaterialGlass)**: the melting glass buttons and menus (MIT; licence ships in the APK).
- **[Font Awesome Free](https://github.com/FortAwesome/Font-Awesome)**: icons (CC BY 4.0, font SIL OFL 1.1; licence ships in the APK).
- **[REDMAGIC wallpapers](https://global.redmagic.gg/blogs/news/get-all-your-redmagic-wallpapers)**: the picture on the 3D phone's screen. It belongs to REDMAGIC and is not under this project's licence.
- **Snapdragon name and logo**: on the chip plate of the 3D phone, as on the real one. They are Qualcomm's trademarks and are not under this project's licence.
- **Android robot**: in the app icon. It is reproduced or modified from work created and shared by Google and used according to terms described in the [Creative Commons 3.0 Attribution License](https://creativecommons.org/licenses/by/3.0/).
- **REDMAGIC logo and name**: on the 3D phone, as on the real one, in the app icon, and as the RedMagic OS tab's icon. They are REDMAGIC's trademarks and are not under this project's licence.

## Licence

GNU General Public License v3.0. See [LICENSE](LICENSE).

These are not covered by it and stay REDMAGIC's: the wallpaper `app/src/main/assets/phone3d/screen.jpg` (see the notice beside it), and the REDMAGIC logo and name wherever they appear: on the 3D phone, in the app icon and in `RedMagicMark.kt`. The Snapdragon name and logo on the 3D phone stay Qualcomm's. This project is not made or endorsed by REDMAGIC or Qualcomm.

# Redmagic Tools

Root hardware and system control for the **RedMagic 10 Pro (NX789J)** on **Evolution X**, with extra
tweaks on RedMagic OS.

Controls the fan, LEDs, shoulder triggers, Magic Key and haptics through the phone's sysfs and
`/proc` nodes as root.

<p align="center">
  <img src="Screenshots/showcase.png" width="85%" alt="Redmagic Tools: Hardware, Home and Software screens" />
</p>

## Before you start

The app writes to hardware nodes as root and is tested on one phone, the RedMagic 10 Pro. On other phones, or without root, only Home and Settings work. After an uninstall, a small root script (`/data/adb/service.d/redmagic_tools.sh`) undoes most of the app's changes and removes itself. It can be switched off in Settings > Backup and reset.

## Features

### Home

- **Your phone**: a 3D model with its fan and lights as they are now, and a label on each part. Pick one of five finishes in Settings > 3D phone.
- **Labels**: temperature, fan speed and level, what the Magic Key does, and the three lights. Set the fan and
  switch the lights right there, or tap a label to open its page.
- **Quick menu**: a round plus button for the lights, the fan, performance mode and Game Mode.
- **System status**: shown when this isn't a RedMagic 10 Pro or root access is missing.
- **Processor**: load, a graph of recent readings, and each CPU cluster's clock.
- **Memory**: RAM and swap.

### Hardware

- **Fan**: on or off, speed 1 to 5, Quiet / Balanced / Turbo curves, temperature control, on in games, on while fast charging.
- **Magic Key**: camera, Game Space, flashlight, vibrate, recorder, Performance mode or an app, by sliding it up or down.
- **Triggers**: shoulder triggers as media and volume keys, with an optional tap-to-unlock.
- **Game trigger mapping**: per-game L/R touch targets for portrait and landscape, with single touch, long press, rapid fire and drag aim. Place them in a floating glass menu over the game. Uses root touch, so it works on custom ROMs.
- **Crosshair**: an aim mark over your games, or over every app, in eight shapes and colours, with size, thickness, opacity and position, and a floating button to hide it. To find it, open a game in Game trigger mapping, tap Place or Edit, and pick Crosshair in the floating menu.
- **Haptics**: trigger feedback strength.
- **Fan LED / Logo LED / Trigger LED**: ready or custom colours, animations and brightness, previewed live.
- **Game Mode**: fan and LED settings applied while a chosen game is open.
- **Call lighting**: LEDs for incoming and connected calls; can pause the fan.
- **Charging**: fan, logo and trigger lights while plugged in.
- **Performance mode**: Balanced, Performance, Extreme and Ultra, with a battery heat guard.
- **Charge separation**: runs the phone from the charger with the battery idle, in games or always.

### Software

- **Ambient display**: tap to show, lift to show, and an always-on display schedule.
- **Display density**: change screen density; reverts unless you confirm.
- **Optimization**: Cache Cleaner and GMS Optimizer.

### RedMagic OS

Tweaks made as an LSPosed module. To use them, turn on Redmagic Tools in LSPosed and restart the phone. The tab is there only on RedMagic OS.

If you have Redmagic Control Center, turn it off in LSPosed or uninstall it. Both apps change the same things.

- **Floating windows**: fixes and a limit for small windows.
- **GameAssist**: tweaks for the game space.
- **Volume Step Control**: media volume steps per press. On other systems it is under Software.
- **Launcher recents**: hides a launcher's card in recents. On other systems it is under Software.

### Notification

- **One notification** for every feature that runs in the background, with quick controls for the fan, performance mode, lights and charge separation.
- In a mapped game it also has Edit targets, and the crosshair can be hidden or turned off from it.
- Choose its controls, or keep it up all the time, in Settings > Quick controls.

### Settings

- **Backup and reset**: save the settings to a file and restore them, turn everything off at once, and clean up after an uninstall.

Theme, dynamic or custom colour, pure black, motion, edge blur, docked or floating navigation bar,
liquid glass for the bar, buttons, sliders and menus with its playground, card blur, connected cards, coloured
cards, background animations, interface sounds in eight styles, touch vibration, °C/°F,
diagnostics, refresh intervals, the setup guide and an About page with credits.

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

## Changelog

See [CHANGELOG.md](CHANGELOG.md).

## Licence

GNU General Public License v3.0. See [LICENSE](LICENSE).

These are not covered by it and stay REDMAGIC's: the wallpaper `app/src/main/assets/phone3d/screen.jpg` (see the notice beside it), and the REDMAGIC logo and name wherever they appear: on the 3D phone, in the app icon and in `RedMagicMark.kt`. The Snapdragon name and logo on the 3D phone stay Qualcomm's. This project is not made or endorsed by REDMAGIC or Qualcomm.

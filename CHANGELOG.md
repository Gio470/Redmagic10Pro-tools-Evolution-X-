# Changelog

## 3.0.0 (2026-12-24)

### New

- **New Home**: the 3D phone fills the page with a label on each part: temperature, fan, Magic Key,
  trigger lights and logo light. Set the fan and switch the lights right there.
- **Quick menu** on Home: a round plus button for the lights, the fan, performance mode and Game
  Mode.
- **RedMagic OS tab**: Floating windows, GameAssist, Volume Step Control and Launcher recents, moved
  in from Redmagic Control Center. They need LSPosed: turn on Redmagic Tools there, then restart the
  phone. The tab shows only on RedMagic OS; on other systems the last two are under Software.
  Settings made in Control Center are taken over once. Then turn Control Center off or uninstall it,
  as both apps change the same things.
- **Crosshair**: an aim mark over your games or every app, in eight shapes, with colour, size,
  thickness, opacity and position. It is in the floating trigger mapping menu.
- **Liquid glass controls**: glass buttons, sliders, tabs and menus through the whole app. They
  follow the Liquid glass switch and the Glass playground, which has more options.
- **Any LED colour**: pick your own colour for the fan, logo and trigger lights.
- **Five phone finishes** in Settings > 3D phone: Lightspeed, Shadow, Moonlight, Dusk and Golden
  Saga.
- **Backup and reset** in Settings: save the settings to a file, restore them, or turn everything
  off at once. After an uninstall, a small root script undoes most of the app's changes. It is on by
  default and can be switched off there.
- **Hold a card** that has a switch, then slide to turn it on or off or open its settings.

### Changed

- **One notification** for everything that runs in the background, with quick controls for the fan,
  performance mode, lights and charge separation. Before, most features had one of their own.
  Triggers, Call lighting and Charging had none, and now show it while they are on.
- The Magic Key and game trigger mapping are now turned off in the app, not from the notification.
- Game Mode turns on Accessibility and Usage access by itself, using root. It needs them to see a
  game open and close.
- Game trigger mapping has new pages and a new floating glass menu.
- The Magic Key page is redesigned.
- The 3D phone is more detailed and better lit, its fan and lights show through the air duct, and
  its lights move in step with the real ones.
- The navigation bar has new animations. Slide a finger over it to switch tabs.
- The tabs leave the screen as you scroll down and come back as you scroll up. Before, they folded
  to a button.
- Settings is now a tab in the floating navigation bar too, in place of its own button.
- A page whose feature has a switch now has an on/off button beside Back. The three light pages also
  have buttons to go from one to the next.
- Fan level has buttons and a level display in place of the slider.
- The LED brightness slider changes a steady light as you drag.
- The status chips under the page titles are gone.

### Fixed

- A dimmed light that is already on no longer flashes at full brightness when its colour or animation
  changes.
- Background checks no longer pile up when the screen goes off and on, which could warm the phone.
- The fan's speed no longer stays on screen for minutes after the fan has stopped.
- Quiet no longer stops the fan.
- Auto fan, or a level set by hand, comes back after a restart.
- After a game, the fan goes back to how it was. Before, it was switched off or kept the game's
  level.
- Game Mode no longer changes the fan and lights in games while it is switched off.
- Triggers, Call lighting and Charging are no longer stopped a minute after leaving the app.
- "Start with the phone" for Triggers works.

### Credits

- The melting glass is from Rahkeen's MaterialGlass (MIT).
- The floating window fixes are from Gio470's FixRedMagicWindow (GPL-3.0), and the GameAssist tweaks
  are from khanhnguyen9872's NubiaToolkit (Apache 2.0).

## 2.3.0 (2026-12-13)

### New

- **LED brightness**: a slider on the Fan, Logo and Trigger LED pages, from 10% to 100%. Each light
  keeps its brightness in Game Mode, Call lighting and Charging too.

### Credits

- The dimming method is from austineyoung2000's Redmagic 11 Toolbox.

## 2.2.0 (2026-12-05)

### New

- **3D phone**: a model of the RedMagic 10 Pro with its fan turning as the real one does, its
  lights lit as they are, and its Magic Key where it sits. Drag to turn it, use two fingers to zoom
  and move it, and tap to reset it or switch views.
- **Home** now opens with the phone, beside the temperature and fan dials and what each light is
  set to. Tap it to go to Hardware.
- **Trigger LED**: colours and animations for the shoulder trigger lights, with its own card in
  Lighting. Game Mode, Call lighting and Charging can set them too.
- **Live previews**: the Fan, Logo and Trigger LED pages, and the Game Mode, Call lighting and
  Charging pages, show the phone lit as you set it, kept at the top while you scroll. Cooling shows
  the fan at the chosen speed, and the Magic Key page shows the key moving when you push it.

### Changed

- Signed with this project's own key instead of the public AOSP test key. Uninstall the old version
  once before installing this one. Its settings are not kept.
- The fan LED colour rotation stops while the screen is off and starts again when it comes on.
- Screen readers can read the temperature and fan dials.

### Fixed

- On Android 15, auto fan control and the lights are no longer stopped after six hours in the
  background, and they can start at boot.
- The lights come back after a restart, an app update, or Android closing the app.
- The colour rotation carries on after a game, a call or charging gives the lights back, instead of
  stopping for good.
- Game Mode no longer turns the fan LED red when the colour rotation is chosen.
- An app update or crash during a game no longer blocks the normal lights afterwards.
- Leaving a game no longer turns on the logo LED when it was never switched on.
- Turning the logo LED on, off and on again quickly no longer loses the last change.
- The Fan LED page can show the colour rotation while charging, and the charging lights come back
  when you close it.

## 2.0.1 (2026-12-03)

### Changed

- New card drawer, after Morphe Manager's: docked to the bottom edge with the screen blurred
  behind it, the title and a close button at the top, and buttons pinned at the bottom. Drag it
  down, tap above it or go back to close it.

## 2.0.0 (2026-12-03)

### New

- **Setup guide** on first launch: welcome, disclaimer, permissions, and a last page for optional
  features, with moving Material 3 Expressive shapes. Replay it from Settings > Setup guide.
- **Quick controls** in the notification shade: fan, performance mode and charge separation, in
  the app's colours. Set up in Settings > Quick controls.
- **Interface sounds** in eight styles: Classic, Soft, Glass, Wood, Bubble, Retro, Sci-fi and
  Mechanical, with a main switch in Settings. Switches sound different turning on and off. Bubble
  is the default. Every sound is generated by `scripts/make_sounds.py`.
- **Touch vibration** across the app, and short messages when an action finishes or fails.
- **About and credits** page in Settings: a 3D app icon you can tilt, app and phone details,
  credits and licenses.
- **Dynamic tint**: the glass navigation bar takes the theme's colour. On by default.
- **Background** permission in the setup guide and Settings, so Android does not stop the app's
  services.
- **Cache Cleaner** shows its progress while it runs.

### Changed

- Settings redesigned as category pages.
- The navigation bar hides and returns more smoothly on scroll, in every style, docked or
  floating, and moves with pages as they open and close.
- Always-on display schedule and its time picker redesigned.
- "Performance mods" is now "Optimization".
- Shorter, plainer text in the setup guide, the permission list and quick controls.
- Setup guide pages fade between each other instead of cutting.
- Licensed under GPL-3.0.

### Fixed

- With the docked navigation bar off, opening Settings from another tab no longer shows that tab.
- Going back from Settings returns to the page you came from.
- GMS Optimizer no longer stops working after a while. It is applied again after a restart, and
  the restrictions that wear off are renewed.

### Removed

- Camera permission. The flashlight never needed it.
- Liquid pump code. The RedMagic 10 Pro has no pump.
- Device checks whose results were never used, so Recheck is quicker.

## 1.0.0 (2026-11-21)

First release.

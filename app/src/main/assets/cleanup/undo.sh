#!/system/bin/sh
# Undoes what Redmagic Tools changed outside its own data. Run by the app's reset, and by
# watch.sh once the app has been uninstalled, so nothing here may need the app itself.
# Safe to run twice.
PKG=com.evolution.redmagictools
DIR=/data/adb/redmagic_tools
RUN=$DIR/undo.run
PARTS=/data/vendor/rmcc_parts
TMP=/data/local/tmp
PATH=/system/bin:$PATH
exec </dev/null >/dev/null 2>&1

installed() { cmd package path "$1"; }
# The stock system, by its build's name or its launcher, which may have been removed for its user.
stock() {
  getprop ro.build.display.id | grep -q '^RedMagicOS' ||
    cmd package list packages -u com.zte.mifavor.launcher | grep -qx package:com.zte.mifavor.launcher
}
put() { [ -e "$2" ] && echo "$1" > "$2"; }

# The notes to go by, set aside: one written from here on is by an app installed again meanwhile.
# Any already there are from a run cut short, and older, so they are the ones that count. Except
# for the density the app set last, where the newest does.
mkdir -p $RUN
for note in $DIR/undo.d/*; do
  [ -f "$note" ] || continue
  if [ -f "$RUN/${note##*/}" ] && [ "${note##*/}" != density.now ]; then rm -f "$note"; else mv -f "$note" $RUN/; fi
done

# The app's root helper puts its own changes back once the app is gone. It gets time to.
helper="DevicePartsCli.*$PKG"
i=0
while pgrep -f "$helper" && [ $i -lt 10 ]; do sleep 1; i=$((i + 1)); done
if pgrep -f "$helper"; then
  pkill -9 -f "$helper"
  put 0 /proc/touchscreen/single_aod
fi

# Charging first: a phone left with this off does not charge until it restarts.
idle=
[ -f $PARTS/charge-owned ] && idle=1
NODES="/sys/class/qcom-battery/battery_charging_enabled
/sys/class/zte_power_supply/*/battery_charging_enabled
/sys/class/power_supply/*/battery_charging_enabled"
for n in $NODES; do [ -e "$n" ] && [ "$(cat "$n")" = 0 ] && idle=1; done
if [ -n "$idle" ]; then
  [ "$(getprop sys.nubia.charge_separation)" = 1 ] && setprop sys.nubia.charge_separation 0
  for n in $NODES; do [ -e "$n" ] && [ "$(cat "$n")" = 0 ] && echo 1 > "$n"; done
fi

# The thermal profile, where one of the app's is still laid over the phone's own.
ours() { grep -q 'rmcc_parts.* /vendor/etc/thermal-engine.conf ' /proc/1/mountinfo; }
if ours; then
  n=0
  while ours && [ $n -lt 5 ]; do
    nsenter -t 1 -m -- umount -l /vendor/etc/thermal-engine.conf || umount -l /vendor/etc/thermal-engine.conf
    n=$((n + 1))
  done
  setprop ctl.restart thermal-engine
fi

# Processor and graphics values, from the copy made before they were changed. Twice, because the
# kernel refuses the two scheduler limits in the wrong order.
SAVED=$PARTS/tuning-before.json
if [ -f $SAVED ]; then
  for n in 1 2; do
    sed -e 's#\\/#/#g' -e 's/\\t/ /g' -e 's/^{"//' -e 's/"}$//' -e 's/","/\n/g' $SAVED |
      while IFS= read -r line || [ -n "$line" ]; do
        put "${line#*\":\"}" "${line%%\":\"*}"
      done
  done
fi
rm -f $SAVED $PARTS/charge-owned
ours || rm -rf $PARTS

# The fan, the lights, and the trigger sensors, which the stock system runs itself.
put 0 /sys/kernel/fan/fan_speed_level
put 0 /sys/kernel/fan/fan_enable
LED=/sys/class/leds/aw22xxx_led
put 2 $LED/effect
put 3 $LED/effect
put 0 $LED/effect
put 1 $LED/cfg
if ! stock; then
  put 0 /sys/class/leds/sar0/mode_operation
  put 0 /sys/class/leds/sar1/mode_operation
fi

# What the app noted down as it changed each thing: how to put that one back.
for note in $RUN/*.sh; do [ -f "$note" ] && sh "$note"; done

# A density set before there were notes.
[ -f $RUN/density.sh ] || [ -f $RUN/density.now ] || { [ -f $TMP/rmcc_dpi_watchdog.sh ] && wm density reset; }
pkill -f '[r]mcc_dpi_watchdog.sh'
rm -f $TMP/rmcc_dpi_watchdog.sh $TMP/rmcc_dpi_keep

# The module's settings. Redmagic Control Center reads the same ones, so they stay if it is here.
if ! installed com.redmagic.control; then
  rm -f /data/system/redmagic_window_mods.conf /data/system/redmagic_volume_controls.conf \
    /data/system/redmagic_volume_controls.conf.new
  if [ -f $TMP/rmcc_gameassist_mods.conf ]; then
    rm -f $TMP/rmcc_gameassist_mods.conf
    installed cn.nubia.gameassist && am force-stop cn.nubia.gameassist
    installed cn.nubia.gamelauncher && am force-stop cn.nubia.gamelauncher
  fi
  for key in rmcc_hide_launcher_recents rmcc_recents_launcher rmcc_recents_home_component; do
    settings delete global $key
  done
fi
# What the module reports about itself is still wanted while the app is here to read it.
if ! installed $PKG; then
  rm -f /data/system/redmagic_tools_window_mods.status
  # Only earlier versions wrote this one, and nothing reads it now.
  installed com.redmagic.control || rm -f $TMP/rmcc_gameassist_mods.status
fi
rm -f /data/system/devices/idc/Vendor_7262_Product_6d63.idc
rmdir /data/system/devices/idc /data/system/devices

# Last, so that a run cut short by a restart is done again in full.
rm -rf $RUN
rmdir $DIR/undo.d
# Without the watcher nothing else is left to clear this folder away.
[ -e /data/adb/service.d/redmagic_tools.sh ] || rm -rf $DIR
exit 0

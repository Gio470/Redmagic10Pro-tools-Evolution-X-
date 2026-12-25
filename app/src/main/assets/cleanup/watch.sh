#!/system/bin/sh
# Redmagic Tools: undoes the app's changes once it has been uninstalled, then removes itself.
#
# Started by the root manager at each restart, and by the app. It checks once and then sleeps in
# inotifyd, which runs it again with what changed as its arguments whenever a file in /data/system
# is replaced. Android replaces packages.list there when an app goes. During an update the app
# never leaves that list.
PKG=com.evolution.redmagictools
DIR=/data/adb/redmagic_tools
LIST=/data/system/packages.list
SELF=/data/adb/service.d/redmagic_tools.sh
PATH=/system/bin:$PATH

# Every doubt means no: still starting, Android not answering, or a list that is not whole.
gone() {
  [ "$(getprop sys.boot_completed)" = 1 ] || return 1
  grep -q '^com.android.shell ' $LIST || return 1
  grep -q "^$PKG " $LIST && return 1
  cmd package path android >/dev/null 2>&1 || return 1
  cmd package path $PKG >/dev/null 2>&1
  [ $? -eq 1 ]
}

# Looked at twice, so that removing the app and installing it again straight away is left alone.
clean_if_gone() {
  gone || return 1
  sleep 15
  gone || return 1
  sh $DIR/undo.sh || return 1
  # Installed again while that ran: these are its own now.
  gone || return 1
  rm -rf $DIR
  rm -f $SELF
}

if [ -n "$2" ]; then
  [ "$3" = packages.list ] || exit 0
  clean_if_gone && kill $PPID
  exit 0
fi

[ -f $DIR/undo.sh ] || exit 0
echo $$ > $DIR/watch.pid
# Out of the app's own group of processes, which Android ends with the app.
echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
clean_if_gone && exit 0
# y is a file moved into the folder. Without inotifyd the check at the next restart is all there is.
[ -x /system/bin/inotifyd ] && exec /system/bin/inotifyd $SELF /data/system:y

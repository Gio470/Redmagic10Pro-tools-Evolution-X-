# Root touch mode's helper, launched by name through app_process as root.
-keep class com.elitedarkkaiser.redmagic.gametrigger.TouchInjectorCli { *; }

# Root device-controls helper and its JNI entry points.
-keep class com.elitedarkkaiser.redmagic.parts.DevicePartsCli { *; }
-keep class com.elitedarkkaiser.redmagic.parts.PartsNative { *; }

# The Xposed module's entry points are named only in assets/xposed_init, and the framework, which
# also has the API they are written against, loads them by that name.
-keep class com.elitedarkkaiser.redmagic.xposed.** { *; }
-dontwarn de.robv.android.xposed.**

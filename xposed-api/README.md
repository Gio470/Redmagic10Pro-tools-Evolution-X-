# xposed-api (compile-time stubs)

Stubs for the small part of the Xposed API that the app's LSPosed module uses
(`app/src/main/java/com/elitedarkkaiser/redmagic/xposed`).

The real API is `de.robv.android.xposed:api:82`, from rovo89's XposedBridge. It is published on
`api.xposed.info`, which is not one of the repositories this project builds from (Google's and Maven
Central).

These files were written for this project and are under its licence, GPL-3.0. They hold the API's class
and method names with empty bodies. The app uses them with `compileOnly`, so they are never packaged
into the APK. On the phone, LSPosed provides the real classes.

The signatures must match the real API exactly, return types included. One that differs still compiles,
and then fails on the phone with `NoSuchMethodError`.

# Tandem

Live TV and on-demand video in one Android app, for phones, tablets and Android TV / Google TV.

Tandem comes with no channels, streams or stream-finding add-ons. You connect services you have the right to use.

## Install

Needs Android 6.0 or later. Download the APK from [Releases](../../releases/latest), or install it from a computer:

```
adb connect <tv-address>:5555
adb install -r tandem-<version>.apk
```

After that, Tandem updates itself. Android asks once for permission to install updates from Tandem.

## Android developer verification

Tandem is not registered with Google. Once Google enforces developer verification where you live, installing or
updating it needs Android's "advanced flow" turned on, or ADB from a computer.

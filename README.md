# Tandem

Live TV and on-demand video in one Android app, for phones, tablets and Android TV / Google TV.
One download covers them all and picks the right layout when it starts.

Tandem comes with no channels, streams or stream-finding add-ons. You connect services you have the right to use.

**[Download the latest version](../../releases/latest)** · [What's new](CHANGELOG.md)

## Features

### Live TV
- Several IPTV services side by side, through an Xtream Codes login or an M3U link.
- A cable-style TV guide with a preview of what is playing (phones keep a channel list).
- Missing channel icons come from the [tv-logos](https://github.com/tv-logo/tv-logos) collection, or you can pick your own. Logos are trademarks of their owners.
- Search by channel name or by what is on, favourites, and groups you can hide, rename and sort. Audio and captions choices and a sleep timer.
- Channel lists refresh by themselves.
- YouTube livestreams (beta), by link or by channel, in YouTube's own player. Adding channels needs your own
  Google API key.

### Movies & TV
- Browse movies and shows, with streams from the Stremio-compatible add-ons you install.
- Continue watching goes back into the stream you used, and offers the next episode.
- Watched ticks, resume where you stopped, and automatic next episode.
- A library of favourites you can sort by date added, name, release year or last watched.

### Playback
- Choose your preferred audio language, and keep the video's shape or stretch it to fill the screen.
- On phones: a miniplayer and picture-in-picture, background play with the screen off, and pause and resume
  from headset buttons.

## Install

Needs Android 6.0 or later.

- **Phone or tablet:** download the APK from [Releases](../../releases/latest) and open it. Android asks you to
  allow installing apps from your browser.
- **TV, from a computer:** turn on debugging on the TV, then run:

```
adb connect <tv-address>:5555
adb install -r tandem-<version>.apk
```

After that, Tandem updates itself. Android asks once for permission to install updates from Tandem.

## Getting started

1. **Live TV:** open Settings > Live TV and sign in to your IPTV service.
2. **Movies & TV:** open Settings > Movies & TV and paste an add-on link. To use a debrid service, set it up on
   the add-on's own page and paste the link that page gives you. Tandem plays links, not torrents.
3. **On a TV without typing:** choose Settings > Movies & TV > Add from a phone or computer, then scan the code
   or type the address into a browser on the same Wi-Fi.

## Phone and TV together

On the TV choose Settings > Devices & updates > Pair with a phone, and on the phone open Settings >
Devices & updates > Scan TV code. Sign-ins, add-ons, favourites and watch history then stay the same on both.
They sync over your home network, encrypted, while Tandem is open on both; nothing goes through a server.

## Issues, requests and questions

Post them in the [Issues tab](../../issues). Choose **[New issue](../../issues/new/choose)**, then the type that fits,
which tags your post for you:

| Type | Tag | Use it for |
| --- | --- | --- |
| Issue | `bug` | Something is not working |
| Request | `request` | A feature or change you would like |
| Question | `question` | How something works |

Issues are public, so never include IPTV sign-ins, server addresses, add-on links or tokens, also in screenshots.

## Android developer verification

Tandem is not registered with Google. Once Google enforces developer verification where you live, installing or
updating it needs Android's "advanced flow" turned on, or ADB from a computer.

## Build

Needs JDK 17 and the Android SDK (platform 35). Point `local.properties` at the SDK, then:

```
./gradlew testDebugUnitTest assembleRelease
```

To sign the APK, add a `keystore.properties` file with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`
for your own key. Without it the APK is unsigned.

## License

Copyright (C) 2026 Rojamies. Tandem is free software under the GNU General Public License, version 3. See
[LICENSE](LICENSE). It comes with no warranty.

**Additional permission under GNU GPL version 3 section 7.** If you modify this Program, or any covered work, by
linking or combining it with the Google Cast SDK and the Google Play services libraries it needs (or modified
versions of those libraries), which are covered by Google's own terms, the licensors of this Program grant you
additional permission to convey the resulting work.

## Third-party software

Uses [libVLC](https://code.videolan.org/videolan/libvlc-android) (LGPL 2.1 or later), unmodified.
Casting uses Google's Cast SDK, which isn't open source. Builds made with `-Pfdroid` leave it out.

## Credits

Corrected posters come from [TVmaze](https://www.tvmaze.com), shared under [CC BY-SA](https://creativecommons.org/licenses/by-sa/4.0/).

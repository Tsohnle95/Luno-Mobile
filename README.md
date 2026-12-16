# Luno Mobile

I wanted to take the music I’d collected on my Mac with me. Once the songs are on my phone, I want to be able to put my headphones on, hit play and forget about whether I have a signal.

Luno Mobile is the Android player I built for that.

**[Download the Android APK](https://github.com/Tsohnle95/Luno-Mobile/releases/latest)** · Android 10 or later · [Updating an existing install](ANDROID_RELEASES.md)

<p align="center">
  <img src="docs/assets/releases/luno-mobile-screen.jpg" width="310" alt="Luno’s Android home screen showing favourite songs, playlists, recently played albums and the current track">
</p>

## Picking up where I left off

The little player at the bottom remembers more than the song. When I open Luno again, my queue is still there, the track is at the same spot and repeat is how I left it.

You can browse the music on your phone, save favourites and make playlists offline. Looking for something new? Connect to the internet to preview tracks and download the ones you want to keep.

## Coming from a Mac?

[Luno Desktop](https://github.com/Tsohnle95/Luno-Desktop) and the Android app understand the same [library export format](contracts/library-export/v1/README.md). You can use either app on its own.

## Build it yourself

I used Kotlin and Jetpack Compose for the app, Room for the library, Media3 for playback and WorkManager for background downloads.

You’ll need the Android SDK, Java 17 and a Java 11 compiler for NewPipeExtractor. Clone with submodules so you get that dependency too.

```sh
git clone --recurse-submodules https://github.com/Tsohnle95/Luno-Mobile.git
cd Luno-Mobile
./gradlew :app:assembleDebug
```

See the [Android development guide](docs/android-development.md) for setup and tests, or run `python3 scripts/verify.py` for the full set of checks.

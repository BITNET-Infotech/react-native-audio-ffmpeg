# @bitnet-infotech/react-native-audio-ffmpeg

Audio processing for React Native: convert, merge, trim, filter and more, powered by FFmpeg and LAME. Built as a New Architecture Turbo Module for Android and iOS.

- Typed helpers for conversion and merging
- Any audio-only FFmpeg command through `run()`
- Live log and progress events through `runAsync()`
- MP3 encoding with LAME

## Contents

- [Requirements](#requirements)
- [Installation](#installation)
- [Quick start](#quick-start)
- [API](#api)
- [Formats](#formats)
- [Behavior to know about](#behavior-to-know-about)
- [Troubleshooting](#troubleshooting)
- [Example app](#example-app)
- [License](#license)

## Requirements

| | Minimum |
|---|---|
| React Native | 0.85, New Architecture (tested on 0.89.1) |
| React | 19.0 |
| iOS | 15.1 |
| Android | API 24 |

Expo Go is not supported, because the library contains native code.

## Installation

```bash
yarn add @bitnet-infotech/react-native-audio-ffmpeg
# or
npm install @bitnet-infotech/react-native-audio-ffmpeg
```

### Android

The MP3 encoder is distributed through JitPack. Add the repository to your app's `android/build.gradle`:

```groovy
allprojects {
    repositories {
        maven { url "https://jitpack.io" }
    }
}
```

If your project declares repositories in `settings.gradle` (`dependencyResolutionManagement`), add it there.

### iOS

```bash
cd ios && pod install
```

Both static linking (default) and `use_frameworks! :linkage => :dynamic` (needed, for example, by Firebase through Swift Package Manager) are supported from version 1.0.3.

## Quick start

```ts
import AudioFFmpeg from '@bitnet-infotech/react-native-audio-ffmpeg';

// Convert; the output extension selects the format
await AudioFFmpeg.convert('/path/in.wav', '/path/out.mp3', { bitrate: 192 });

// Join files in order
await AudioFFmpeg.merge(['/path/a.mp3', '/path/b.wav'], '/path/joined.m4a');

// Long job with progress
const sessionId = await AudioFFmpeg.runAsync('-i "/path/in.wav" -y "/path/out.flac"', {
  onProgress: e => console.log(e.time, e.speed),
  onComplete: e => console.log(e.returnCode === 0 ? 'done' : e.output),
});
```

All paths must be local file system paths. `content://` URIs and asset URLs must be copied to a file first.

## API

| Method | Description | Returns |
|---|---|---|
| `run(command)` | Run FFmpeg arguments (without the leading `ffmpeg`) | `Promise<AudioSession>` |
| `runAsync(command, callbacks?)` | Run with live events | `Promise<string>` (session id) |
| `cancel(sessionId)` | Cancel a `runAsync` job (not MP3 output) | `Promise<void>` |
| `convert(input, output, options?)` | Convert a file | `Promise<AudioSession>` |
| `merge(inputs, output)` | Concatenate two or more files | `Promise<AudioSession>` |
| `onLog(cb)` / `onProgress(cb)` / `onComplete(cb)` | Events from all sessions; call `.remove()` when done | `EmitterSubscription` |
| `getVersion()` | FFmpegKit version | `string` |

For trimming, speed, volume, mixing and loudness normalization, use `run()`: see the [recipes](./USAGE.md).

### Types

```ts
interface AudioSession {
  returnCode: number; // 0 = success
  output: string;     // log text
  duration: number;   // ms
}

interface AudioConvertOptions {
  sampleRate?: number;  // Hz
  bitrate?: number;     // kbps
  channels?: 1 | 2;
  quality?: number;     // MP3: LAME quality 0 (best) to 9 (fastest); otherwise -q:a
  ffmpegArgs?: string;  // extra FFmpeg arguments
}

interface AudioProgressEvent { sessionId: string; time: number; size: number; bitrate: number; speed: number }
interface AudioLogEvent      { sessionId: string; line: string }
interface AudioCompleteEvent { sessionId: string; returnCode: number; output: string }
```

`convert()` also accepts `options` as a raw argument string, for example `'-b:a 128k -ac 1'`.

## Formats

**Input:** detected from the file content, not the extension.

**Output:** selected by the extension.

| Extension | Encoder |
|---|---|
| `.mp3` | LAME (default 128 kbps) |
| `.m4a`, `.aac` | AAC |
| `.flac` | FLAC |
| `.wav` | 16-bit PCM |

OGG/Vorbis and Opus encoding are **not supported**: the bundled FFmpeg build does not include those encoders. Video is not supported.

## Behavior to know about

**MP3 output** is produced in two steps (FFmpeg to a temporary WAV, then LAME). As a result:

- The `.mp3` path must follow `-y` or be the last argument.
- An existing file is only overwritten with `-y`.
- Audio with more than two channels is downmixed to stereo.
- Use `-b:a` for bitrate (`-ab` is ignored). VBR is not available.
- `runAsync` reports completion only: no log or progress events, and `cancel()` has no effect.

**Errors differ by platform.** When FFmpeg fails, iOS usually rejects the promise, while Android resolves with a non-zero `returnCode`. Handle both:

```ts
try {
  const result = await AudioFFmpeg.convert(input, output);
  if (result.returnCode !== 0) throw new Error(result.output);
} catch (error) {
  // conversion failed
}
```

**Event cleanup.** `runAsync` removes its listeners when the job completes only if you pass `onComplete`.

## Troubleshooting

| Problem | Fix |
|---|---|
| `pod install`: "transitive dependencies that include statically linked binaries ... lame.xcframework" | Update to 1.0.3 or later. |
| Gradle cannot resolve `TAndroidLame` | Add the JitPack repository (see [Android](#android)). |
| `runAsync` callbacks never fire with a `file:` or `link:` install | Two copies of React Native are bundled. Block the library's `node_modules` in `metro.config.js`, as [`example/metro.config.js`](./example/metro.config.js) does. |
| App closes at launch when built with the iOS 27 SDK | Your app must adopt the UIScene life cycle; see [`AppDelegate.swift`](./example/ios/AudioFFmpegExample/AppDelegate.swift) and `Info.plist` in the example. |
| "Native module not found" | Rebuild the native app after installing, and check that the New Architecture is enabled. |

## Example app

[`example/`](./example/) shows conversion and merging on React Native 0.89.1. See its [README](./example/README.md).

## Links

- [Usage recipes](./USAGE.md)
- [Issues](https://github.com/BITNET-Infotech/react-native-audio-ffmpeg/issues)

## License

GPL-3.0, see [LICENSE](./LICENSE). Check that its obligations are compatible with your app before shipping. FFmpeg and LAME are distributed under their own licenses.

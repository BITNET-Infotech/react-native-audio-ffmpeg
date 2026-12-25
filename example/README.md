# Example app

Demonstrates the library on React Native 0.89.1.

| Tab | What it shows |
|---|---|
| Convert | Pick a file and convert it to MP3, AAC, FLAC or WAV with progress and cancel (not for MP3) |
| Merge | Pick two or more files and join them |

## Run

Requires Node 22.11 or later, Xcode for iOS and the Android SDK for Android.

```bash
cd example
yarn install
cd ios && pod install && cd ..

yarn start      # Metro
yarn android    # in a second terminal
yarn ios
```

To test iOS with dynamic frameworks: `USE_FRAMEWORKS=dynamic pod install`.

## Local library

The library is linked with `link:../`, so changes in `../src` reload through Metro. Native changes need a rebuild. `metro.config.js` blocks the library's own `node_modules`, so that only one copy of React Native is bundled.

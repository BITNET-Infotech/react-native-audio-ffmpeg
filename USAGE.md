# Usage recipes

Installation and API reference are in the [README](./README.md).

## File paths

Use a file system library such as [`react-native-fs`](https://github.com/itinance/react-native-fs) to get writable directories. Quote every path inside a command.

```ts
import RNFS from 'react-native-fs';

const input  = `${RNFS.DocumentDirectoryPath}/song.wav`;
const output = `${RNFS.CachesDirectoryPath}/out.m4a`;
```

Files picked from the system file picker are often `content://` or security-scoped URLs. Copy them into your app's directory first (the [example app](./example/src/components/FilePicker.tsx) does this).

## Recipes

### Convert

```ts
await AudioFFmpeg.convert(input, `${dir}/out.mp3`, { bitrate: 320 });
await AudioFFmpeg.convert(input, `${dir}/mono.wav`, { channels: 1, sampleRate: 16000 });
await AudioFFmpeg.convert(input, `${dir}/out.m4a`, '-b:a 192k');
```

### Trim

`-ss` is the start and `-t` the length, in seconds.

```ts
// Re-encode
await AudioFFmpeg.run(`-ss 60 -t 90 -i "${input}" -y "${dir}/clip.m4a"`);

// Copy without re-encoding (same format in and out, not MP3)
await AudioFFmpeg.run(`-ss 60 -t 90 -i "${input}" -c copy -y "${dir}/clip.wav"`);
```

### Change speed (pitch preserved)

```ts
await AudioFFmpeg.run(`-i "${input}" -filter:a "atempo=1.5" -y "${dir}/fast.mp3"`);
```

### Change volume

```ts
await AudioFFmpeg.run(`-i "${input}" -filter:a "volume=0.5" -y "${dir}/quiet.mp3"`);
```

### Mix two tracks

The second track plays at 20% volume.

```ts
await AudioFFmpeg.run(
  `-i "${voice}" -i "${music}" ` +
  `-filter_complex "[1:a]volume=0.2[bg];[0:a][bg]amix=inputs=2:duration=longest[a]" ` +
  `-map "[a]" -y "${dir}/mixed.mp3"`
);
```

### Normalize loudness (EBU R128)

```ts
await AudioFFmpeg.run(
  `-i "${input}" -af "loudnorm=I=-16:TP=-1.5:LRA=11" -ar 44100 -y "${dir}/normalized.mp3"`
);
```

### Read file information

```ts
const info = await AudioFFmpeg.run(`-i "${input}" -f null -`);
console.log(info.output); // duration, codec, sample rate, channels
```

### Progress percentage

`e.time` is the position in milliseconds. Progress events are not available for MP3 output.

```ts
await AudioFFmpeg.runAsync(`-i "${input}" -y "${dir}/out.m4a"`, {
  onProgress: e => setPercent(Math.min(100, (e.time / totalMs) * 100)),
  onComplete: e => setDone(e.returnCode === 0),
});
```

## Permissions

The app sandbox (documents and cache directories) needs no permission on either platform.

The library's Android manifest already declares the storage and audio read permissions. If you read shared storage directly, request them at runtime with `PermissionsAndroid`. Files chosen with the system picker do not need this.

const { getDefaultConfig, mergeConfig } = require('@react-native/metro-config');
const path = require('path');

const root = path.resolve(__dirname, '..');

/**
 * Metro config for the example app.
 *
 * Key settings:
 *  - watchFolders: also watch the library root so live edits to the lib
 *    are reflected immediately without re-installing.
 *  - resolver.blockList: keep a single copy of react-native in the bundle.
 *  - resolver.extraNodeModules: when the lib does `require('react-native')`,
 *    resolve it from THIS app's node_modules, not the lib's (which has none).
 */
const config = {
  watchFolders: [root],

  resolver: {
    // A second copy of react-native has its own event emitter, so native events never reach JS
    blockList: [
      path.join(root, 'node_modules'),
      path.join(__dirname, 'node_modules/@bitnet-infotech/react-native-audio-ffmpeg/node_modules'),
    ].map(dir => new RegExp(`^${dir.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}/.*`)),
    extraNodeModules: new Proxy(
      {},
      {
        get: (_, name) =>
          path.join(__dirname, 'node_modules', name),
      }
    ),
  },
};

module.exports = mergeConfig(getDefaultConfig(__dirname), config);

# AutoMix stem worker

An optional local CPU separator for [vc-addon-discs](https://github.com/saboooor/media-vc-addon). The player controls its lifetime. There is no listening socket. Audio stays in memory and travels over the child process's standard streams. The plugin works without this worker with stem mixing turned off.

## Server setup

Use a stem-capable plugin build and a 64-bit JDK 17 or newer that meets your server's requirements. Use a server on which you can start a local Java process and load native CPU libraries. The pinned ONNX Runtime JAR includes Linux x64 and arm64, Windows x64 and macOS arm64 libraries. Test your own hardware with both songs playing.

1. Get `automix-stem-worker-1.1.0-dev.2.jar` and `SHA256SUMS` from the [matching prerelease](https://github.com/saboooor/automix-core/releases/tag/v1.1.0-dev.2). Verify the worker checksum. Keep the installer outside the server’s `plugins` directory.
2. From the server root, run this command as the server owner. It downloads about 85 MB over HTTPS to the plugin's data directory. To install offline, run it on another computer and copy the resulting `automix-stems` folder into the same location on the server.

```sh
java -jar automix-stem-worker-1.1.0-dev.2.jar install plugins/vc-addon-discs/automix-stems
```

3. The directory should contain `worker.jar`, `onnxruntime.jar` and `UVR_MDXNET_1_9703.onnx`. Only the server owner should be able to change these files. The installer verifies exact sizes and SHA-256 digests and reuses matching files. The worker checks the runtime and model again at startup. There is no download during playback.
4. In the jukebox’s **Mixing** menu, enable **AutoMix** and cycle **Stem mixing** to **Auto**, **Vocals first** or **Beat first**. Start a fresh queue of seekable tracks. The outgoing and incoming tracks both need a decoded buffer. A normal blend remains available for short, unaligned or manual transitions.
5. To turn the effect off, cycle **Stem mixing** to **Off**. To remove the worker, stop the server and remove the `automix-stems` folder. Stop the server before replacing an installed worker.

## Resources and troubleshooting

One optional worker handles all jukeboxes. It uses up to two inference threads, a 256 MiB Java heap limit and additional native memory. The process stays resident after first use until server shutdown. Each armed 48 kHz stream stores about 4.4 MiB of PCM plus model windows. The host decodes 7.5 seconds ahead on new tracks and seeks, which can add startup time.

The model estimates a vocal and subtracts it from the original to obtain the backing. It needs two inferences per four seconds of a sustained overlap. If a device falls behind or several pairs compete, the mixer returns to its normal blend. Pauses and time stretching follow the playback clock. No samples are added to the track. If the plugin reports a missing worker, check the three filenames and the data folder. A startup or inference timeout, bad checksum or unsupported runtime is logged on the server. Rerun the installer after stopping the server to recover missing or damaged assets.

## Build and verify

From the repository root with JDK 21, run `./gradlew clean build`. The installer is under `worker/build/libs/`. By default, tests cover transport, invalid assets, stereo transforms and timing with no model download. Set `AUTOMIX_MODEL` to the verified ONNX file for the real CPU test.

```sh
AUTOMIX_MODEL=/path/to/UVR_MDXNET_1_9703.onnx ./gradlew :worker:test --rerun-tasks
```

## Credits and licenses

The worker combines the [MIT mixer](../LICENSE) with the [GPLv3 spectrum component](../mdx/ORIGIN.md) and is distributed under [GPLv3](../mdx/LICENSE) with the [original notice](../mdx/NOTICE). The model is [UVR-MDX-NET 3](NOTICE-UVR-MDX-NET.txt) by Ultimate Vocal Remover and core developers Anjok07 and aufr33. The runtime is [Microsoft ONNX Runtime](https://github.com/microsoft/onnxruntime/blob/v1.32.0/LICENSE) 1.32.0. These two assets are installed separately. Their pinned locations and checksums are recorded in [VocalModel](../src/main/java/ca/saboor/discs/audio/mix/VocalModel.java) and [WorkerFiles](src/main/java/app/voidhack/extension/applemusic/sing/WorkerFiles.java).

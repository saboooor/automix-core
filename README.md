# AutoMix Core

A Java 8 library for beat-matched transitions in [Saboor Patches for Apple Music](https://github.com/saboooor/apple-music-patches) and [vc-addon-discs](https://github.com/saboooor/media-vc-addon). No runtime dependencies, Android SDK, server, account, or network access are needed to process audio.

## What the listener hears

A stable beat lets the next song join gradually. The new track's mids and highs first play over the outgoing bassline. The two songs trade bass over at most eight beats, then the outgoing mids can linger over the new rhythm. A gentle, optional sweep uses a high-pass on the incoming track and a low-pass on the outgoing track. When the centre of both stereo mixes is crowded, the quieter vocal range is attenuated. This also affects centred instruments. The filters cannot isolate individual stems.

AutoMix picks whole four-beat bars based on tempo, beat confidence, energy, key and centre activity. The limit is 64 beats, 32 seconds, or a third of either song, whichever is shortest. A late start can use a shorter window. The player keeps its fallback fade when fewer than eight beats fit or the timing is unreliable.

| Overlap | Duration at 120 BPM | Outgoing phrase if eligible |
| --- | --- | --- |
| 8–12 beats | 4–6 s | 1 beat |
| 16–28 beats | 8–14 s | 2 beats |
| 32–60 beats | 16–30 s | 4 beats |
| 64 beats | 32 s | 8 beats |

A clear, uncrowded beat can repeat twice around the bass change. Five-millisecond crossfades smooth the joins. Repeats replace frames in place, so the queue and video keep moving. The loop adds no playback time. A late cue, interrupted stream or near-silent phrase cancels the repeat.

## Use the library

Build with JDK 21 and the Gradle wrapper. The compiled library targets Java 8.

```sh
./gradlew clean build
```

The [release](https://github.com/saboooor/automix-core/releases/tag/v1.0.0) includes the library JAR, sources and SHA-256 checksums. For a source dependency, declare the repository in `settings.gradle.kts` and the tagged module in the consuming project.

```kotlin
// settings.gradle.kts
val localAutoMix = providers.gradleProperty("autoMixCoreDir").orNull
if (localAutoMix != null) {
    includeBuild(localAutoMix)
} else {
    sourceControl {
        gitRepository(uri("https://github.com/saboooor/automix-core.git")) {
            producesModule("ca.saboor:automix-core")
        }
    }
}
```

```kotlin
// build.gradle.kts
dependencies {
    implementation("ca.saboor:automix-core:v1.0.0")
}
```

Both players pin the Git tag in `gradle/libs.versions.toml`. To test a local checkout, pass `-PautoMixCoreDir=/absolute/path/to/automix-core` to the player's usual Gradle command. To ship a change, release a new tag, update each consumer's pin and rebuild it. Installed builds contain their own copy.

## Integrate a player

1. Supply beat grids, tempo estimates, energy, key and stereo centre information. Use `MixRules` for timing and candidate scores. Use `Overlap.preferredBeats`, `budget` and `fit` to select a complete window. Recheck the local beat grid and the available audio before seeking.
2. Compute `MixRules.gains` on the playback clock. Automatic gains preserve the fade ratio and limit their sum to one. This guards against aligned peaks in normalized input. Additional gain or EQ downstream can still clip.
3. For an eligible transition, create a `BeatLoop.Cue` with `BeatLoop.plan`. Use the outgoing media clock in milliseconds before the mix tempo adjustment to drive a `BeatLoop.Gate`. Account for queued samples when calling from a decoder. After a late start, use `Cue.shortened` to align to the remaining bars.
4. Process outgoing PCM after time stretching and before filtering. Use `BeatLoop.process` for planar buffers or `select` and `sample` for interleaved frames. Call `discard` on a seek and clear the cue after the mix.
5. Give each decoder its own `MixFilter`. Publish immutable `MixFilter.Shape.at(progress, incoming, centreRisk, sweep, overlapBeats)` values. Process planar mono or stereo blocks in place with `process`. For interleaved stereo use `prepare` once per block, then `sample`, `left` and `right` per frame. Restore `Shape.FLAT` on exit and reset state on seek or format changes. Keep user EQ separate.

Player-specific work stays in the adapters. Apple Music supplies analysis, renderer clocks and ordinary or lossless PCM. The jukebox analyzes local audio and tracks transmitted frames and decoder queues. The players own their time stretchers, settings and UI.

## License

[MIT](LICENSE). Keep the notice with redistributed copies. The shared code originated in the [AutoMix module in Saboor Patches](https://github.com/saboooor/apple-music-patches/tree/7cc9b062546cd007e47f5f8a6fd77a285e107ef0/automix-core). The Gradle wrapper carries its own license headers.

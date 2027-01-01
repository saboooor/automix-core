# Working on AutoMix Core

Keep reusable AutoMix behavior here so both players share changes. Keep host analysis, clocks, PCM conversions, UI and settings in the Apple Music and vc-addon-discs adapters.

- Use JDK 21 and run `./gradlew clean build`. Keep the main mixer and MDX transform compatible with Java 8 and free of runtime dependencies. The optional Java 17 worker owns the server inference runtime.
- Exercise mono, planar stereo and interleaved stereo when changing sample processing. Check beat timing, interruptions, bypass and the return to live audio.
- Test both consumers with `-PautoMixCoreDir=/absolute/path/to/automix-core` before updating their Git tag pins. Rebuild both consumers to pick up a new tag.
- Retain the MIT notice in distributions.

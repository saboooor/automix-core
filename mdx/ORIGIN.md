# AutoMix MDX

This component contains the original vocal separation patch's spectrum transform and test. They were moved unchanged from [Saboor Patches](https://github.com/saboooor/apple-music-patches/tree/2f57c96aabacdadb7740e09a86e4394b5b107729/extensions/applemusic/sing) on January 1, 2027. The [GPLv3 license](LICENSE) and [project notice](NOTICE) are preserved here. The package name keeps the Android JNI symbol compatible.

The Android extension uses the native transform when available. The server worker uses the Java fallback. Both use a 6144-point periodic Hann window, a 1024-frame hop and four spectral planes. The model and ONNX Runtime are installed separately.

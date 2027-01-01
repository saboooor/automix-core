// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

/** The stereo waveform contract used by the on-device UVR-MDX-NET 3 separator. */
public interface VocalModel {
    int RATE = 44_100;
    int FRAMES = 255 * 1024;
    int SAMPLES = FRAMES * 2;
    long MODEL_BYTES = 29_704_436L;
    String FILE = "UVR_MDXNET_1_9703.onnx";
    String SHA256 = "e02220e80d8253f4c2209f8924298b2b686bbdf2868b788ff5500fb9bd94aadc";
    String URL = "https://huggingface.co/Francasio/sing-android-weights-db/resolve/"
            + "988da1f91b7941690aefa892c44cb4ffe5af8f8c/" + FILE;

    /** Called on a worker, with interleaved stereo at RATE. Write a time-aligned vocal estimate. */
    void separate(float[] mixed, float[] vocals) throws Exception;
}

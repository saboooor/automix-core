// SPDX-License-Identifier: GPL-3.0-only
package app.voidhack.extension.applemusic.sing;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ca.saboor.discs.audio.mix.VocalModel;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.Map;

/** Server equivalent of the Android patch's stereo CPU path. One session per worker. */
final class CpuSeparator implements VocalModel, AutoCloseable {
    private static final long[] SHAPE = {1, 4, MdxSpectrum.BINS, MdxSpectrum.TIME_STEPS};
    private final MdxSpectrum spectrum = new MdxSpectrum();
    private final float[] features = new float[MdxSpectrum.TENSOR_SIZE];
    private final FloatBuffer input = buffer(), output = buffer();
    private final OrtSession session;
    private final OnnxTensor in, out;
    private final Map<String, OnnxTensor> inputs, outputs;

    CpuSeparator(Path model, int threads) throws OrtException {
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(threads);
            options.setInterOpNumThreads(1);
            options.setMemoryPatternOptimization(false);
            options.addConfigEntry("session.intra_op.allow_spinning", "0");
            options.addConfigEntry("session.inter_op.allow_spinning", "0");
            session = env.createSession(model.toString(), options);
        }
        try {
            in = OnnxTensor.createTensor(env, input, SHAPE);
            try {
                out = OnnxTensor.createTensor(env, output, SHAPE);
            } catch (Exception | Error failure) {
                in.close();
                throw failure;
            }
        } catch (Exception | Error failure) {
            session.close();
            throw failure;
        }
        inputs = Map.of("input", in);
        outputs = Map.of("output", out);
    }

    @Override public void separate(float[] mixed, float[] vocals) throws OrtException, IOException {
        if (MdxSignal.silent(mixed, vocals)) return;
        spectrum.forward(mixed, features);
        input.clear().put(features);
        try (OrtSession.Result result = session.run(inputs, outputs)) {
            if (result.size() != 1) throw new IOException("Unexpected model output");
            output.clear().get(features);
        }
        spectrum.inverse(features, vocals);
        MdxSignal.suppressNoise(mixed, vocals);
        for (float sample : vocals) if (!Float.isFinite(sample)) throw new IOException("Invalid vocal samples");
    }

    private static FloatBuffer buffer() {
        return ByteBuffer.allocateDirect(MdxSpectrum.TENSOR_SIZE * Float.BYTES)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    @Override public void close() throws OrtException {
        in.close();
        out.close();
        session.close();
    }
}

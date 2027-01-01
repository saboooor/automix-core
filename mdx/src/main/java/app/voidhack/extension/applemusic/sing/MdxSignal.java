// SPDX-License-Identifier: GPL-3.0-only
package app.voidhack.extension.applemusic.sing;

import java.util.Arrays;

/** MDX produces a small non-zero waveform even for digital silence. Keep that bias out of both stems. */
final class MdxSignal {
    private static final int HOP = 441; // 10 ms at the model rate
    private static final double FLOOR = .0006, OPEN = .003;
    private MdxSignal() {}

    /** Clear previously used output buffers as well as skipping unnecessary work. */
    static boolean silent(float[] stereo, float[] vocals) {
        for (float v : stereo) if (Math.abs(v) > FLOOR) return false;
        Arrays.fill(vocals, 0);
        return true;
    }

    // Measure the original stereo signal, never the estimate. A single gain for both channels
    // protects the stereo image. Interpolate over a hop to avoid a gate click at quiet edges.
    static void suppressNoise(float[] stereo, float[] vocals) {
        int frames = stereo.length / 2;
        double from = level(stereo, 0);
        for (int begin = 0; begin < frames; begin += HOP) {
            int end = Math.min(frames, begin + HOP);
            double to = level(stereo, end);
            if (from != 1 || to != 1) {
                for (int i = begin; i < end; ++i) {
                    double t = (double) (i - begin) / (end - begin);
                    float gain = (float) (from + (to - from) * t * t * (3 - 2 * t));
                    vocals[i*2] *= gain;
                    vocals[i*2+1] *= gain;
                }
            }
            from = to;
        }
    }

    private static double level(float[] stereo, int frame) {
        int start = Math.max(0, (frame - HOP) * 2);
        int end = Math.min(stereo.length, (frame + HOP) * 2);
        double energy = 0;
        for (int i = start; i < end; ++i) energy += (double) stereo[i] * stereo[i];
        double rms = Math.sqrt(energy / (end - start));
        double t = Math.max(0, Math.min(1, (rms - FLOOR) / (OPEN - FLOOR)));
        return t * t * (3 - 2 * t);
    }
}

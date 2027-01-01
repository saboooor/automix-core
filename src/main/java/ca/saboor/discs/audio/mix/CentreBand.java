// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

/** A smoothed mid/side cut. Subtract the same band from left and right so the side channel survives. */
public final class CentreBand {
    private final double bassCoeff, voiceCoeff, smoothing;
    private double bass, voice, depth;

    public CentreBand(int sampleRate) {
        bassCoeff = 1 - Math.exp(-2 * Math.PI * 280 / sampleRate);
        voiceCoeff = 1 - Math.exp(-2 * Math.PI * 3400 / sampleRate);
        smoothing = 1 - Math.exp(-1.0 / (sampleRate * 0.015));
    }

    public float reduction(float left, float right, double target) {
        double centre = 0.5 * (left + right);
        bass += bassCoeff * (centre - bass);
        voice += voiceCoeff * (centre - voice);
        depth += smoothing * (target - depth);
        return (float) ((voice - bass) * depth);
    }

    public boolean idle() {
        return depth < 0.00001;
    }

    public void reset() {
        bass = voice = depth = 0;
    }
}

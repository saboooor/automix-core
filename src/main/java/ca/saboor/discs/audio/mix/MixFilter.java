// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

/**
 * Centre attenuation, bass handoff and a gentle sweep for one mono or stereo stream.
 * The playback thread publishes immutable shapes. Each decoder owns its filter state.
 */
public final class MixFilter {
    public static final class Shape {
        public static final Shape FLAT = new Shape(1, 0, 0, false);
        public final double bass, cut, hz;
        public final boolean incoming;

        private Shape(double bass, double cut, double hz, boolean incoming) {
            this.bass = bass;
            this.cut = cut;
            this.hz = hz;
            this.incoming = incoming;
        }

        /** As real stems come in, back off filters that would remove the remaining voice or bass. */
        public Shape withStems(double amount) {
            if (this == FLAT || !(amount > 0)) return this;
            double dry = 1 - Math.min(1, amount);
            return new Shape(1 - dry * (1 - bass), cut * dry, hz, incoming);
        }

        public static Shape at(double progress, boolean incoming, double centreRisk, boolean sweep) {
            return at(progress, incoming, centreRisk, sweep, 0);
        }

        public static Shape at(double progress, boolean incoming, double centreRisk, boolean sweep,
                               int overlapBeats) {
            if (!Double.isFinite(progress)) return FLAT;
            double t = Math.min(1, Math.max(0, progress));
            double bassIn = MixRules.bassIn(t, overlapBeats);
            centreRisk = Double.isFinite(centreRisk) ? Math.max(0, Math.min(1, centreRisk)) : 0;
            double hz = !sweep ? 0 : incoming ? MixRules.incomingHighPass(t) : MixRules.outgoingLowPass(t);
            return new Shape(incoming ? bassIn : 1 - bassIn,
                    MixRules.centreCut(t, incoming, centreRisk), hz, incoming);
        }
    }

    private static final double MAX_WET = .45;
    private final int rate;
    private final double bassAlpha, smoothing;
    private final CentreBand centre;
    private final Channel left = new Channel(), right = new Channel();
    private Shape shape = Shape.FLAT;
    private double bass = 1, depth, alpha = 1, targetDepth, targetAlpha = 1;
    private boolean highPass, active;
    private float l, r;

    public MixFilter(int sampleRate) {
        if (sampleRate <= 0) throw new IllegalArgumentException("Invalid sample rate");
        rate = sampleRate;
        bassAlpha = coefficient(180);
        smoothing = 1 - Math.exp(-1.0 / (rate * .020));
        centre = new CentreBand(rate);
    }

    private double coefficient(double hz) {
        return 1 - Math.exp(-2 * Math.PI * hz / rate);
    }

    /** Set the target once per block. When bypassed, leave the cutoff in place as the depth decays. */
    public void prepare(Shape next) {
        shape = next;
        if (next != Shape.FLAT) {
            active = true;
            highPass = next.incoming;
        }
        targetDepth = next.hz > 0 ? MAX_WET * (1 - next.bass) : 0;
        targetAlpha = next.hz > 0 ? coefficient(Math.min(next.hz, rate * .45)) : alpha;
    }

    private final class Channel {
        private double low, sweepLow;

        float filter(double x) {
            low += bassAlpha * (x - low);
            double dry = x - (1 - bass) * low;
            // Complementary bands from one non-resonant pole, kept warm even in bypass.
            sweepLow += alpha * (dry - sweepLow);
            double y = dry - depth * (highPass ? sweepLow : dry - sweepLow);
            return (float) Math.min(1, Math.max(-1, y));
        }
    }

    private void advance() {
        bass += smoothing * (shape.bass - bass);
        depth += smoothing * (targetDepth - depth);
        alpha += smoothing * (targetAlpha - alpha);
    }

    /** Interleaved stereo adapters call this once per frame after prepare. */
    public void sample(float a, float b) {
        if (!Float.isFinite(a)) a = 0;
        if (!Float.isFinite(b)) b = 0;
        float cut = centre.reduction(a, b, shape.cut);
        advance();
        l = left.filter(a - cut);
        r = right.filter(b - cut);
    }

    public float left() { return l; }
    public float right() { return r; }

    /** Planar adapters supply one block in place. Mono has no stereo centre to attenuate. */
    public void process(Shape next, float[][] pcm, int offset, int length) {
        if (pcm.length == 0 || pcm.length > 2 || length == 0) return;
        if (next == Shape.FLAT && !active) return;
        if (next == Shape.FLAT && bass > .99999 && depth < .00001 && centre.idle()) {
            reset();
            return;
        }
        prepare(next);
        float[] a = pcm[0];
        if (pcm.length == 1) {
            for (int i = offset; i < offset + length; i++) {
                advance();
                a[i] = left.filter(Float.isFinite(a[i]) ? a[i] : 0);
            }
        } else {
            float[] b = pcm[1];
            for (int i = offset; i < offset + length; i++) {
                sample(a[i], b[i]);
                a[i] = l;
                b[i] = r;
            }
        }
    }

    public void reset() {
        shape = Shape.FLAT;
        centre.reset();
        left.low = left.sweepLow = right.low = right.sweepLow = 0;
        bass = alpha = targetAlpha = 1;
        depth = targetDepth = 0;
        active = highPass = false;
        l = r = 0;
    }
}

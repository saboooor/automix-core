// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

/**
 * An outgoing-only loop. It substitutes PCM frames in place while the underlying
 * player advances normally. No seek, additional queue entry, latency or tempo reset.
 */
public final class BeatLoop {
    private static final int SEAM_MS = 5;

    /** One immutable cue per transition. The audio thread never reads a playback clock. */
    public static final class Cue {
        public final int beats, repeats;
        public final long captureAtMs;
        public final double phraseMs;
        private final long lateLimitMs;
        private final double beatMs, tempo;
        private final int overlapBeats;

        private Cue(int beats, double beatMs, int overlapBeats, double tempo) {
            this.beats = beats;
            // Leave at least 1/16 of the transition clear. Keep short fills from
            // turning into a long stutter when the player offers extra bars.
            repeats = Math.min(6, overlapBeats * 7 / (16 * beats));
            this.beatMs = beatMs;
            this.tempo = tempo;
            this.overlapBeats = overlapBeats;
            captureAtMs = Math.round((overlapBeats / 2 - beats) * beatMs);
            phraseMs = beats * beatMs / tempo;
            lateLimitMs = Math.min(150, Math.round(beatMs * 0.35));
        }

        /** Preserve an approved cue's tempo when a late start leaves fewer complete bars. */
        public Cue shortened(int beatsLeft) {
            if (beatsLeft == overlapBeats) return this;
            if (beatsLeft < Overlap.MIN_BEATS || beatsLeft > overlapBeats || beatsLeft % 4 != 0) return null;
            return new Cue(phraseBeats(beatsLeft), beatMs, beatsLeft, tempo);
        }
    }

    /**
     * Use a rhythmic fill centred on the bass handover only on reliable, uncrowded transitions.
     * beatMs is measured before the mix ramp. Both players place the loop after time stretching.
     */
    public static Cue plan(double beatMs, int overlapBeats, double confidence, double centreRisk,
                           double outgoingTempoAdjustment) {
        if (!(beatMs >= 265 && beatMs <= 1200 && confidence >= 0.70 && confidence <= 1
                && centreRisk >= 0 && centreRisk < 0.5
                && outgoingTempoAdjustment >= 0.92 && outgoingTempoAdjustment <= 1.08)) return null;
        if (overlapBeats < Overlap.MIN_BEATS || overlapBeats > Overlap.MAX_BEATS || overlapBeats % 4 != 0)
            return null;
        return new Cue(phraseBeats(overlapBeats), beatMs, overlapBeats, outgoingTempoAdjustment);
    }

    private static int phraseBeats(int overlapBeats) {
        // Capture a complete phrase ending at the handover.
        return overlapBeats >= 64 ? 8 : overlapBeats >= 32 ? 4 : overlapBeats >= 16 ? 2 : 1;
    }

    /** Owned by the transition clock. A late or interrupted transition cannot fire a stale cue. */
    public static final class Gate {
        private Cue cue;
        private long last = -1;
        private boolean started;

        public Gate(Cue cue) { this.cue = cue; }

        public Cue at(long elapsedMs) {
            if (cue == null) return null;
            if (elapsedMs < last || !started && elapsedMs > cue.captureAtMs + cue.lateLimitMs) {
                cue = null;
                return null;
            }
            last = elapsedMs;
            if (elapsedMs < cue.captureAtMs) return null;
            started = true;
            return cue;
        }
    }

    private final int rate;
    private Cue selected;
    private float[] phrase;
    private int frames, seam, position, pass, fadeStart, repeatFrames;
    private double energy;
    private float left, right;

    public BeatLoop(int sampleRate) { rate = sampleRate; }

    /** Call once per audio buffer. Repeated control messages must never restart a finished loop. */
    public boolean select(Cue cue) {
        if (cue != selected) {
            discard();
            selected = cue;
            if (cue != null && rate >= 8000 && rate <= 192000) {
                frames = (int) Math.round(rate * cue.phraseMs / 1000.0);
                seam = rate * SEAM_MS / 1000;
                repeatFrames = frames * cue.repeats;
                fadeStart = 2 * frames;
                phrase = new float[2 * (frames + seam)];
            }
        }
        return phrase != null;
    }

    /** Forget buffered samples but remember the consumed cue across a seek or interrupted stream. */
    public void discard() {
        phrase = null;
        position = pass = 0;
        energy = 0;
    }

    public float left() { return left; }
    public float right() { return right; }

    /** One in, one out. Samples in the original phrase are always passed through unchanged. */
    public void sample(float l, float r) {
        left = l;
        right = r;
        if (phrase == null) return;
        if (!Float.isFinite(l) || !Float.isFinite(r)) {
            discard();
            return;
        }
        int index = 2 * position;
        if (pass == 0) {
            phrase[index] = l;
            phrase[index + 1] = r;
            energy += (double) l * l + (double) r * r;
            if (++position == frames) {
                // Reject a near-silent capture instead of muting a perfectly audible next bar.
                if (energy < frames * 2 * 0.003 * 0.003) {
                    discard();
                    return;
                }
                position = 0;
                pass = 1;
            }
            return;
        }

        if (position < seam) {
            // Keep the continuation of the captured waveform. Crossfade that tail into each
            // restart without shortening a single beat.
            int tail = frames * 2 + index;
            if (pass == 1) {
                phrase[tail] = l;
                phrase[tail + 1] = r;
            }
            double mix = MixRules.ease((double) position / (seam - 1));
            left = (float) (phrase[tail] * (1 - mix) + phrase[index] * mix);
            right = (float) (phrase[tail + 1] * (1 - mix) + phrase[index + 1] * mix);
        } else {
            left = phrase[index];
            right = phrase[index + 1];
        }
        // One continuous release across phrase boundaries. Complementary gains
        // keep correlated samples bounded and reach exactly live PCM at the end.
        int frame = (pass - 1) * frames + position;
        if (frame >= fadeStart) {
            double live = MixRules.ease((double) (frame - fadeStart) / (repeatFrames - 1 - fadeStart));
            left = (float) (left * (1 - live) + l * live);
            right = (float) (right * (1 - live) + r * live);
        }
        if (++position == frames) {
            if (pass == selected.repeats) discard();
            else {
                pass++;
                position = 0;
            }
        }
    }

    /** Planar mono and stereo input, as supplied by the voice server. */
    public void process(Cue cue, float[][] pcm, int offset, int length) {
        if (pcm.length == 0 || pcm.length > 2 || !select(cue)) return;
        float[] a = pcm[0], b = pcm[pcm.length - 1];
        for (int i = offset; i < offset + length && phrase != null; i++) {
            sample(a[i], b[i]);
            a[i] = left;
            b[i] = right;
        }
    }
}

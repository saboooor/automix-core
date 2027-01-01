// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

/** Stateless rules shared between the jukebox and the Android player. No host or network dependencies. */
public final class MixRules {
    private MixRules() {}

    /** Incoming playback multiplier. Zero means the pair should use a plain fade. */
    public static double match(double outBeatMs, double inBeatMs, double incomingRate, double limit) {
        if (!(outBeatMs > 0 && inBeatMs > 0 && incomingRate > 0 && limit > 0 && limit <= 0.15)) return 0;
        double ratio = inBeatMs / (outBeatMs * incomingRate);
        // Two beats of the faster song can occupy one beat of the slower song.
        if (ratio > 1.5) ratio *= 0.5;
        else if (ratio < 0.75) ratio *= 2;
        if (!(ratio >= 1 - limit - 1e-9 && ratio <= 1 + limit + 1e-9)) return 0;
        return Math.max(1 - limit, Math.min(1 + limit, ratio));
    }

    /** Key encoding is C..B = 0..11 for major, 12..23 for minor, -1 if uncertain. */
    public static double harmony(int a, int b) {
        if (a < 0 || b < 0 || a >= 24 || b >= 24) return 0.5;
        if (a == b) return 1;
        int fifthsA = ((a % 12 + (a >= 12 ? 3 : 0)) * 7) % 12;
        int fifthsB = ((b % 12 + (b >= 12 ? 3 : 0)) * 7) % 12;
        int distance = Math.abs(fifthsA - fifthsB);
        distance = Math.min(distance, 12 - distance);
        if (distance == 0) return 0.94;
        if (distance == 1) return a / 12 == b / 12 ? 0.88 : 0.68;
        if (a % 12 == b % 12) return 0.65;
        return Math.max(0.08, 0.79 - distance * 0.12);
    }

    /** A quiet or unknown voice on either side should not trigger centre attenuation. */
    public static double overlapRisk(double outCentre, double inCentre) {
        return ease((Math.min(outCentre, inCentre) - 0.44) / 0.41);
    }

    /** Higher is better. Preserve a good introduction unless another cue is meaningfully better. */
    public static double score(double confidence, double speed, double limit, double energySimilarity,
                               double harmony, double overlapRisk, long cueMs) {
        double stretch = Math.min(1, Math.abs(speed - 1) / limit);
        return 0.60 * confidence + 0.25 * (1 - stretch) + 0.15 * energySimilarity
                + 0.20 * (harmony - 0.5) - 0.18 * overlapRisk - 0.03 * cueMs / 60000.0;
    }

    public static double ease(double progress) {
        double x = Math.max(0, Math.min(1, progress));
        return x * x * (3 - 2 * x);
    }

    /** Meet at the geometric mean while keeping each deck inside its allowed speed range. */
    public static double sharedTempo(double incomingMatch, double outgoingStart) {
        double lower = Math.max(0.92 / outgoingStart, 0.92 / incomingMatch);
        double upper = Math.min(1.08 / outgoingStart, 1.08 / incomingMatch);
        return Math.max(lower, Math.min(upper, 1 / Math.sqrt(incomingMatch)));
    }

    public static double tempoRamp(double progress, double shared) {
        return 1 + (shared - 1) * ease(progress / 0.35);
    }

    /** Equal-power amplitude angle with a stable middle for the bass handoff. */
    public static double fadePosition(double progress, boolean matched) {
        double ramp = matched ? 0.30 : 0.40;
        if (progress < ramp) return 0.5 * ease(progress / ramp);
        if (progress > 1 - ramp) return 0.5 + 0.5 * ease((progress + ramp - 1) / ramp);
        return 0.5;
    }

    /** Per-renderer amplitudes for a single playback clock update. */
    public static final class Gains {
        public final double outgoing, incoming;

        private Gains(double outgoing, double incoming) {
            this.outgoing = outgoing;
            this.incoming = incoming;
        }
    }

    /** Preserve the fade ratio and any cue attenuation without amplifying aligned peaks. */
    public static Gains gains(double progress, boolean matched, double outgoingStart, double incomingTarget) {
        return gains(progress, matched, outgoingStart, incomingTarget, true);
    }

    /** A manually configured equal-power crossfade can opt out of the automatic peak cap. */
    public static Gains gains(double progress, boolean matched, double outgoingStart, double incomingTarget,
                              boolean protectPeaks) {
        double position = fadePosition(progress, matched);
        double angle = Math.PI * .5 * position;
        double out = outgoingStart * (position == 1 ? 0 : Math.cos(angle));
        // At the handoff both decks must round to the same integer volume in voice players.
        double in = incomingTarget * (position == .5 ? Math.cos(angle) : Math.sin(angle));
        double scale = protectPeaks ? Math.max(1, out + in) : 1;
        return new Gains(out / scale, in / scale);
    }

    public static double bassIn(double progress) {
        return bassIn(progress, 0);
    }

    /** Leave space on both sides of the handoff for one song's mids over the other song's beat. */
    public static double bassIn(double progress, int overlapBeats) {
        // A long blend should not spend ten seconds sharing the low end. Keep the
        // short fade curve, but exchange the basslines over at most two bars.
        double width = overlapBeats > 0 ? Math.min(.30, 8.0 / overlapBeats) : .30;
        return ease(.5 + (progress - .5) / width);
    }

    /** Attenuate the quieter voice, then hand the centre to the incoming song. */
    public static double centreCut(double progress, boolean incoming, double risk) {
        double both = ease(progress / 0.24) * ease((1 - progress) / 0.24);
        double handoff = ease((progress - 0.32) / 0.36);
        return risk * both * (0.08 + 0.40 * (incoming ? 1 - handoff : handoff));
    }

    public static double outgoingLowPass(double progress) {
        return progress <= 0.4 ? 0 : 20000 * Math.pow(0.06, ease((progress - 0.4) / 0.6));
    }

    public static double incomingHighPass(double progress) {
        return progress >= 0.6 ? 0 : 800 * Math.pow(0.025, ease(progress / 0.6));
    }
}

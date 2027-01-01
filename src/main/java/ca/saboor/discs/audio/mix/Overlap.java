// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

/** Common limits for a beat-matched transition. Durations here are playback milliseconds. */
public final class Overlap {
    public static final int MIN_BEATS = 8;
    public static final int MAX_BEATS = 64;
    public static final int MAX_MS = 32_000;

    private Overlap() {}

    /** Reserve at least two thirds of each song outside this transition. */
    public static double budget(double outgoingMs, double incomingMs) {
        return Math.max(0, Math.min(MAX_MS, Math.min(outgoingMs, incomingMs) / 3));
    }

    /** Only extend a reliable grid. Missing key or energy information is neutral (0.5). */
    public static int preferredBeats(double confidence, double speed, double harmony,
                                     double centreRisk, double energySimilarity) {
        if (!(confidence >= .55 && confidence <= 1 && speed >= .92 && speed <= 1.08)) return 0;
        if (centreRisk >= .5 || harmony < .32) return MIN_BEATS;
        if (confidence < .70 || centreRisk > .35 || energySimilarity < .35) return 16;
        if (confidence < .82 || centreRisk > .20 || harmony < .45) return 32;
        if (confidence >= .90 && harmony >= .68 && energySimilarity >= .65 &&
                Math.abs(speed - 1) <= .040000001) return MAX_BEATS;
        return 48;
    }

    /** Keep complete four-beat bars, even on a short track or a slow grid. Zero requests a plain fade. */
    public static int fit(int requestedBeats, double beatMs, double availableMs) {
        if (!(beatMs >= 265 && beatMs <= 1200 && availableMs > 0 && requestedBeats >= MIN_BEATS)) return 0;
        int beats = Math.min(Math.min(MAX_BEATS, requestedBeats), (int) (Math.min(MAX_MS, availableMs) / beatMs));
        return beats < MIN_BEATS ? 0 : beats / 4 * 4;
    }

    /** Fallback windows are re-aligned to a later bar when preparation or buffering is late. */
    public static int shorter(int beats) {
        if (beats > 48) return 48;
        if (beats > 32) return 32;
        if (beats > 24) return 24;
        if (beats > 16) return 16;
        if (beats > 12) return 12;
        return beats > MIN_BEATS ? MIN_BEATS : 0;
    }
}

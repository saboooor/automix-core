// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

/** One transition shared by two independently clocked decoders. No audio is exchanged between them. */
public final class StemMix {
    public enum Mode {
        OFF, AUTO, VOCALS_FIRST, BEAT_FIRST;

        public Mode next() {
            return this == OFF ? AUTO : this == AUTO ? VOCALS_FIRST : this == VOCALS_FIRST ? BEAT_FIRST : OFF;
        }

        public static Mode parse(String name) {
            if ("AUTO".equals(name)) return AUTO;
            if ("VOCALS_FIRST".equals(name)) return VOCALS_FIRST;
            if ("BEAT_FIRST".equals(name)) return BEAT_FIRST;
            return OFF;
        }
    }

    public final class Deck {
        private final boolean incomingDeck;
        private double voiceShare = -1;
        private volatile boolean ready;
        private volatile boolean audible;

        private Deck(boolean incomingDeck) {
            this.incomingDeck = incomingDeck;
        }

        // Called on the analysis worker, never on the audio thread. Resolve once
        // per pair so a later verse cannot flip the two roles mid-transition.
        void observe(double voiceEnergy, double backingEnergy) {
            if (resolved != Mode.AUTO) return;
            synchronized (StemMix.this) {
                if (resolved != Mode.AUTO || voiceShare >= 0 || !enabled) return;
                voiceShare = voiceEnergy / Math.max(1e-6, voiceEnergy + backingEnergy);
                if (incoming.voiceShare >= 0 && outgoing.voiceShare >= 0) {
                    // Prefer the incoming vocal in a near tie, keeping loops available.
                    resolved = outgoing.voiceShare > incoming.voiceShare + .04
                            ? Mode.BEAT_FIRST : Mode.VOCALS_FIRST;
                }
            }
        }

        /** Return to the ordinary blend on both decks if either estimate is missing. */
        void available(boolean value) {
            ready = value;
            if (!value) audible = false;
        }

        void audible(boolean value) { audible = value; }
        boolean needsOrder() { return resolved == Mode.AUTO; }
        boolean wanted() { return enabled; }
        void giveUp() { stop(); }
        boolean needsWindow() { return enabled && progress < 1; }

        double target() {
            if (!ready()) return 0;
            Mode order = resolved;
            boolean vocal = incomingDeck == (order == Mode.VOCALS_FIRST);
            double strength = isolation(progress, order, incomingDeck);
            return vocal ? strength : -strength;
        }
    }

    public final Mode mode;
    public final Deck outgoing, incoming;
    private volatile Mode resolved;
    private volatile double progress;
    private volatile boolean enabled = true;

    /** Only deliberate, beat-aligned overlaps leave time to separate both decks and ease back out. */
    public static boolean eligible(Mode mode, boolean beatMatched, long durationMs) {
        return mode != null && mode != Mode.OFF && beatMatched && durationMs >= 8_000;
    }

    /** Repeating a captured outgoing vocal sounds like a stuck syllable. */
    public static boolean allowBeatLoop(Mode mode) { return mode != Mode.BEAT_FIRST; }

    public StemMix(Mode mode) {
        if (mode == null || mode == Mode.OFF) throw new IllegalArgumentException("Choose a stem order");
        this.mode = mode;
        resolved = mode;
        incoming = new Deck(true);
        outgoing = new Deck(false);
    }

    /** The configured mode stays unchanged. AUTO is returned until both estimates arrive. */
    public Mode order() { return resolved; }
    public boolean ready() { return enabled && resolved != Mode.AUTO && incoming.ready && outgoing.ready; }
    public boolean active() { return ready() && (incoming.audible || outgoing.audible); }

    public void update(double fraction) {
        progress = Double.isFinite(fraction) ? Math.min(1, Math.max(0, fraction)) : 0;
    }

    public void stop() { enabled = false; }
    public boolean stopped() { return !enabled; }

    /**
     * The host fades the outgoing track to zero and starts the incoming track at zero.
     * Remove the competing part of the old song once, keeping it out until that deck
     * stops. Introduce the rest of the new song only after the middle of the mix.
     */
    public static double isolation(double progress, Mode mode, boolean incoming) {
        if (mode == null || mode == Mode.OFF || mode == Mode.AUTO || !Double.isFinite(progress)) return 0;
        double offset = mode == Mode.VOCALS_FIRST ? 0 : .07;
        return incoming ? 1 - MixRules.ease((progress - .53 - offset) / .32)
                : MixRules.ease((progress - .04 - offset) / .30);
    }

    /** A positive level isolates vocals. A negative level removes the estimate from the original. */
    public static float sample(float original, float vocals, double level) {
        if (!Float.isFinite(original)) return 0;
        if (level == 0 || !Float.isFinite(vocals) || !Double.isFinite(level)) return original;
        double target = level > 0 ? vocals : (double) original - vocals;
        double output = original + (target - original) * Math.min(1, Math.abs(level));
        return (float) Math.max(-1, Math.min(1, output));
    }
}

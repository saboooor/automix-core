// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

import java.util.concurrent.Executor;

import static ca.saboor.discs.audio.mix.VocalModel.*;

/**
 * A decoder-side lookahead queue. Arm it at a track boundary, before the first sample.
 * It retains original-rate samples in memory. Workers see only an aligned analysis copy.
 * Audio callbacks never wait for a worker, load a model, or perform I/O.
 */
public final class StemStream {
    private static final int STEP_SECONDS = 4;
    private static final int OVERLAP_MS = 300;
    // Use the first estimate for 4.95 s, then crossfade over 300 ms. Both MDX
    // estimates stay away from the transform edges (400 ms head, 270 ms tail).
    private static final int HISTORY_MS = 400;
    private static final int HOLD_MS = 950;
    public static final int LOOKAHEAD_MS = 7500;

    private final int rate, delay, step, hold, overlap, history, capacity;
    private final Executor executor;
    private final VocalModel model;
    private final float[] pcm;
    private final double slew;
    private final long windowLength;
    private volatile long written;
    private long played, origin;
    private long submitted = -1;
    private volatile boolean running, cancelled, failed;
    private boolean ended;
    private volatile Window result;
    private Window previous, current, next;
    private volatile StemMix.Deck deck;
    private double level, target, applied;
    private float left, right;

    private static final class Window {
        final long start;
        final StemMix.Deck owner;
        final float[] voice;

        Window(long start, StemMix.Deck owner, float[] voice) {
            this.start = start;
            this.owner = owner;
            this.voice = voice;
        }
    }

    public StemStream(int rate, Executor executor, VocalModel model) {
        if (!supports(rate) || executor == null || model == null) throw new IllegalArgumentException();
        this.rate = rate;
        this.executor = executor;
        this.model = model;
        step = rate * STEP_SECONDS;
        hold = rate * HOLD_MS / 1000;
        overlap = rate * OVERLAP_MS / 1000;
        history = rate * HISTORY_MS / 1000;
        delay = rate * LOOKAHEAD_MS / 1000;
        // Keep the preceding step accessible while the sibling deck owns the model. In
        // particular a fast decoder can fill the entire lookahead before job #2 starts.
        capacity = delay + history + step;
        windowLength = ((long) FRAMES * rate + RATE - 1) / RATE;
        pcm = new float[capacity * 2];
        slew = 1 - Math.exp(-1.0 / (rate * .025));
    }

    public static boolean supports(int rate) {
        return rate == 24000 || rate == 32000 || rate == 44100 || rate == 48000
                || rate == 88200 || rate == 96000 || rate == 176400 || rate == 192000;
    }

    /** Refresh availability and dispatch at most one job per decoder. Call once per packet. */
    public void prepare(StemMix.Deck requested) {
        if (deck != requested) {
            if (deck != null) deck.available(false);
            deck = requested;
            if (deck != null && Math.abs(level) < 1e-6) {
                // Start a fresh window on the actual handoff, even 3.99s into an idle grid.
                // Never spend the first request estimating already played audio.
                origin = played;
                submitted = -1;
                previous = current = next = result = null;
            }
        }
        update();
    }

    private void update() {
        long start = played - (played - origin) % step;
        if (current != null && current.start < start) {
            previous = current;
            current = null;
        }
        if (previous != null && played >= previous.start + step + hold + overlap) previous = null;
        if (next != null && next.start <= start) {
            if (next.start == start) current = next;
            next = null;
        }
        Window delivered = result;
        if (delivered != null) {
            result = null;
            if (delivered.owner == deck) {
                if (delivered.start > start) next = delivered;
                else if (delivered.start == start) current = delivered;
                else if (played < delivered.start + step + hold + overlap) previous = delivered;
            }
        }
        // One missed seam can otherwise toggle the vocal on and off every four seconds
        // on a slow device. After the overlap expires, stay dry for this transition.
        if (deck != null && (failed || current == null && start > origin && played - start >= hold))
            deck.giveUp();
        if (deck == null || !deck.wanted() || failed || cancelled) {
            if (deck != null) deck.available(false);
            target = 0;
            return;
        }
        // The previous estimate still covers the start of this step. Do not dip
        // back to the full song while the next estimate is in flight.
        deck.available(current != null || previous != null && played - start < hold);
        target = deck.target();
        deck.audible(Math.abs(applied) > .01);
        if (!deck.needsWindow() || running || result != null) return;
        long needed = submitted < start ? start : start + step;
        // Never ask for a stale portion of the ring, even if a worker fell far behind.
        if (needed - history < written - capacity) needed += step;
        if (needed <= submitted || needed > start + step || needed >= written) return;
        long end = needed - history + windowLength;
        if (end > written && !ended) return;
        final long at = needed;
        final long limit = written;
        final StemMix.Deck owner = deck;
        running = true;
        try {
            executor.execute(() -> analyze(at, limit, owner));
            submitted = needed;
        } catch (RuntimeException rejected) {
            running = false;
            failed = true;
        }
    }

    private boolean valid(StemMix.Deck owner) {
        return !cancelled && owner == deck && owner.needsWindow();
    }

    private void analyze(long start, long limit, StemMix.Deck owner) {
        try {
            if (!valid(owner)) return;
            long first = start - history;
            if (first < written - capacity) return;
            float[] input = new float[SAMPLES], voice = new float[SAMPLES];
            resample(first, limit, input);
            if (!valid(owner) || first < written - capacity) return;
            model.separate(input, voice);
            if (!valid(owner)) return;
            // Reject corrupt output as a whole. A bad window must never poison subsequent PCM.
            double energy = 0, reference = 0, vocalEnergy = 0, backingEnergy = 0;
            boolean decide = owner.needsOrder();
            for (int i = 0; i < SAMPLES; i++) {
                float v = voice[i];
                if (!Float.isFinite(v) || Math.abs(v) > 4) throw new IllegalStateException("Invalid vocal estimate");
                energy += (double) v * v;
                reference += (double) input[i] * input[i];
                // Compare the same four seconds used for the first playback step.
                // Exclude the pre-roll and the model's padded window edges.
                if (decide && i >= 2 * RATE * HISTORY_MS / 1000 && i < 2 * RATE * (HISTORY_MS + 1000 * STEP_SECONDS) / 1000) {
                    double backing = input[i] - v;
                    vocalEnergy += (double) v * v;
                    backingEnergy += backing * backing;
                }
            }
            if (energy > reference * 4 + SAMPLES * 1e-9)
                throw new IllegalStateException("Vocal estimate exceeds the input energy");
            if (valid(owner)) {
                if (decide) owner.observe(vocalEnergy, backingEnergy);
                result = new Window(start, owner, voice);
            }
        } catch (Exception | LinkageError | OutOfMemoryError failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            if (valid(owner)) failed = true;
        } finally {
            running = false;
        }
    }

    /** Zero pad the ends, anti-alias before decimation and preserve exact sample-grid phase. */
    private void resample(long first, long limit, float[] output) {
        if (rate == RATE) {
            for (int i = 0; i < FRAMES; i++) {
                long index = first + i;
                if (index < 0 || index >= limit) continue;
                int at = 2 * (int) (index % capacity);
                output[2 * i] = pcm[at];
                output[2 * i + 1] = pcm[at + 1];
            }
            return;
        }
        double cutoff = Math.min(1.0, (double) RATE / rate);
        int radius = (int) Math.ceil(10 / cutoff);
        int phases = RATE / gcd(rate, RATE);
        float[][] taps = new float[phases][2 * radius];
        for (int phase = 0; phase < phases; phase++) {
            double frac = ((long) phase * rate % RATE) / (double) RATE;
            double weight = 0;
            for (int j = 0; j < 2 * radius; j++) {
                double d = j - radius + 1 - frac;
                double x = Math.PI * cutoff * d;
                double v = (x == 0 ? 1 : Math.sin(x) / x) * (.5 + .5 * Math.cos(Math.PI * d / radius));
                taps[phase][j] = (float) v;
                weight += v;
            }
            for (int j = 0; j < 2 * radius; j++) taps[phase][j] /= weight;
        }
        for (int i = 0; i < FRAMES; i++) {
            long center = first + (long) i * rate / RATE;
            float[] coefficients = taps[i % phases];
            long base = center - radius + 1;
            int low = (int) Math.max(0, first - base);
            low = (int) Math.max(low, -base);
            int high = (int) Math.min(coefficients.length, Math.min(limit, first + windowLength) - base);
            if (low >= high) continue;
            int at = (int) ((base + low) % capacity) * 2;
            double l = 0, r = 0;
            for (int j = low; j < high; j++) {
                float coeff = coefficients[j];
                l += pcm[at++] * coeff;
                r += pcm[at++] * coeff;
                if (at == pcm.length) at = 0;
            }
            output[2 * i] = (float) l;
            output[2 * i + 1] = (float) r;
        }
    }

    private static int gcd(int a, int b) {
        while (b != 0) { int r = a % b; a = b; b = r; }
        return a;
    }

    /** Feed one frame. True means exactly one frame is available via left() and right(). */
    public boolean push(float l, float r) {
        if (ended || cancelled) throw new IllegalStateException("Stream is closed");
        int index = 2 * (int) (written % capacity);
        pcm[index] = Float.isFinite(l) ? l : 0;
        pcm[index + 1] = Float.isFinite(r) ? r : 0;
        written++;
        return written - played > delay && render();
    }

    public void finish() {
        ended = true;
        update();
    }

    public int remaining() { return cancelled ? 0 : (int) (written - played); }
    public boolean drain() { return ended && !cancelled && played < written && render(); }
    public float left() { return left; }
    public float right() { return right; }
    public double amount() { return Math.min(1, Math.abs(applied)); }
    public boolean failed() { return failed; }

    private boolean render() {
        if ((played - origin) % step == 0) update();
        int index = (int) (played % capacity) * 2;
        left = pcm[index];
        right = pcm[index + 1];
        level += (target - level) * slew;
        applied = 0;
        if (Math.abs(level) > 1e-6 && (current != null || previous != null)) {
            long phase = (played - origin) % step;
            double blend = previous == null ? 1 : MixRules.ease((double) (phase - hold) / overlap);
            double now = current != null ? blend : 0;
            double prev = previous != null ? 1 - blend : 0;
            double sum = now + prev;
            if (sum > 0) {
                float vl = (float) ((voice(current, 0) * now + voice(previous, 0) * prev) / sum);
                float vr = (float) ((voice(current, 1) * now + voice(previous, 1) * prev) / sum);
                applied = level * sum;
                left = StemMix.sample(left, vl, applied);
                right = StemMix.sample(right, vr, applied);
            }
        }
        played++;
        return true;
    }

    /** Cubic interpolation of only the estimated stem. The original samples are never resampled. */
    private float voice(Window w, int channel) {
        if (w == null) return 0;
        long scaled = (played - w.start + history) * RATE;
        int i = (int) (scaled / rate) * 2 + channel;
        float[] data = w.voice;
        if (i < 2 || i + 4 >= data.length) return 0;
        double t = (double) (scaled % rate) / rate;
        double a = data[i - 2], b = data[i], c = data[i + 2], d = data[i + 4];
        return (float) (b + .5 * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a))));
    }

    /** Discard queued PCM on seek or stop. Create a fresh stream for the new timeline. */
    public void cancel() {
        cancelled = true;
        if (deck != null) deck.available(false);
        deck = null;
        previous = current = next = result = null;
        level = target = applied = 0;
    }
}

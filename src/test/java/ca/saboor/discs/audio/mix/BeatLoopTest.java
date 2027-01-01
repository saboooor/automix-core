// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class BeatLoopTest {
    private static BeatLoop.Cue cue(int beats) {
        return BeatLoop.plan(500, beats, .95, .1, 1);
    }

    @Test public void timingFollowsTheStretchedBeatAndTheLiveClock() {
        double middle = MixRules.sharedTempo(.9375, 1);
        BeatLoop.Cue longLoop = BeatLoop.plan(500, 16, .94, .1, middle);
        assertEquals(2, longLoop.beats);
        assertEquals(3000, longLoop.captureAtMs);
        assertEquals(1000 / middle, longLoop.phraseMs, 1e-9);
        assertEquals(1, cue(8).beats);
        assertEquals(1500, cue(8).captureAtMs);
        assertEquals(2500, cue(12).captureAtMs);
        BeatLoop.Gate gate = new BeatLoop.Gate(longLoop);
        assertNull(gate.at(2999));
        assertNull(gate.at(2999));
        assertSame(longLoop, gate.at(3010));
        assertSame(longLoop, gate.at(3010));
        assertSame(longLoop, gate.at(4800));
        assertNull(gate.at(2900));
        assertNull(gate.at(3000));
        assertNull(new BeatLoop.Gate(longLoop).at(3500));
    }

    @Test public void fullBarsRepeatInLongMixesAndReleaseInTimeForTheTempoRamp() {
        for (int n = 8; n <= 64; n += 4) {
            BeatLoop.Cue loop = cue(n);
            assertEquals(n >= 64 ? 8 : n >= 32 ? 4 : n >= 16 ? 2 : 1, loop.beats);
            assertEquals(n * 250, loop.captureAtMs + loop.phraseMs, .01);
            assertTrue(loop.repeats >= 3 && loop.repeats <= 6);
            assertTrue(loop.captureAtMs + (1 + loop.repeats) * loop.phraseMs <= n * 500 * .9375);
        }
        assertNull(cue(10));
        assertNull(cue(68));
    }

    @Test public void uncertainCrowdedAndUnsupportedTransitionsNeverArm() {
        assertNull(cue(4));
        assertNull(BeatLoop.plan(500, 16, .69, 0, 1));
        assertNull(BeatLoop.plan(500, 16, 1, .5, 1));
        assertNull(BeatLoop.plan(500, 16, 1, 0, 0));
        assertNull(BeatLoop.plan(Double.NaN, 8, 1, 0, 1));
        assertNull(BeatLoop.plan(500, 8, Double.NaN, 0, 1));
        assertFalse(new BeatLoop(384000).select(cue(16)));
        assertFalse(new BeatLoop(0).select(cue(16)));
    }

    @Test public void exactStereoRepeatAcrossArbitraryBlockBoundaries() {
        for (int rate : new int[] { 8000, 44100, 48000, 96000, 192000 }) {
            for (int beats : new int[] { 8, 12, 16, 24, 32, 48, 64 }) {
                BeatLoop.Cue cue = BeatLoop.plan(468.75, beats, .9, 0, 1.024);
                int n = (int) Math.round(rate * cue.phraseMs / 1000);
                int seam = rate * 5 / 1000;
                int release = (1 + cue.repeats) * n;
                int end = release + 90;
                float[][] data = new float[2][end + 18];
                for (int ch = 0; ch < 2; ch++) {
                    for (int i = 0; i < data[ch].length; i++) {
                        data[ch][i] = (float) ((ch == 0 ? .4 : -.23) * Math.sin(.013 * i + ch));
                    }
                }
                float[][] original = {data[0].clone(), data[1].clone()};
                BeatLoop loop = new BeatLoop(rate);
                int offset = 9;
                for (int i = 0; i < end;) {
                    int block = Math.min(end - i, 1 + (i * 31 + 29) % 1699);
                    loop.process(cue, data, offset + i, block);
                    i += block;
                }
                assertFalse(loop.select(cue));
                for (int ch = 0; ch < 2; ch++) {
                    for (int i = -offset; i < end + offset; i++) {
                        if (i >= n && i < 3 * n && i % n >= seam) {
                            assertEquals(original[ch][offset + i % n], data[ch][offset + i], 0);
                        } else if (i < n || i >= release) {
                            assertEquals(original[ch][offset + i], data[ch][offset + i], 0);
                        }
                    }
                }
            }
        }
    }

    @Test public void seamsAreSmoothAndReleaseIntoCurrentLiveAudio() {
        float[] pcm = new float[16500];
        Arrays.fill(pcm, 0, 4000, .75f);
        Arrays.fill(pcm, 4000, pcm.length, -.75f);
        BeatLoop.Cue cue = cue(8);
        BeatLoop loop = new BeatLoop(8000);
        loop.process(cue, new float[][]{pcm}, 0, pcm.length);
        for (int pass = 1; pass <= 3; pass++) {
            int start = pass * 4000;
            assertEquals(-.75f, pcm[start], 0);
            assertEquals(.75f, pcm[start + 39], .001f);
            for (int i = start + 1; i <= start + 40; i++) {
                assertTrue(Math.abs(pcm[i] - pcm[i - 1]) < .06f);
            }
        }
        assertEquals(0, pcm[14000], .001);
        for (int i = 12040; i < 16000; i++) {
            assertTrue(pcm[i] <= pcm[i-1] && pcm[i-1] - pcm[i] < .001);
        }
        assertEquals(-.75f, pcm[15999], 0);
        assertEquals(-.75f, pcm[16000], 0);
        assertFalse(loop.select(cue));
    }

    @Test public void silenceOrBadPcmDoesNotReplaceTheFollowingBeat() {
        for (float sample : new float[] { 0, .0001f, Float.NaN, Float.POSITIVE_INFINITY }) {
            BeatLoop loop = new BeatLoop(8000);
            BeatLoop.Cue cue = cue(8);
            float[][] data = new float[1][12000];
            Arrays.fill(data[0], 0, 4000, sample);
            Arrays.fill(data[0], 4000, 12000, .4f);
            loop.process(cue, data, 0, 12000);
            assertFalse(loop.select(cue));
            assertEquals(.4f, data[0][5000], 0);
        }
    }

    @Test public void interruptionCannotReuseOldSamplesAndNewCueCanStart() {
        BeatLoop loop = new BeatLoop(48000);
        BeatLoop.Cue first = cue(8);
        assertTrue(loop.select(first));
        for (int i = 0; i < 26000; i++) loop.sample(.45f, -.2f);
        loop.discard();
        assertFalse(loop.select(first));
        loop.sample(.1f, -.11f);
        assertEquals(.1f, loop.left(), 0);
        assertEquals(-.11f, loop.right(), 0);
        assertTrue(loop.select(cue(8)));
        assertFalse(loop.select(null));
    }

    @Test public void aShortenedMixRecomputesTheCaptureAndPreservesTheStretchedBeat() {
        BeatLoop.Cue longCue = BeatLoop.plan(500, 64, .94, .07, 1.03);
        assertSame(longCue, longCue.shortened(64));
        for (int n = 8; n < 64; n += 4) {
            BeatLoop.Cue shorter = longCue.shortened(n);
            BeatLoop.Cue fresh = BeatLoop.plan(500, n, .94, .07, 1.03);
            assertEquals(fresh.captureAtMs, shorter.captureAtMs);
            assertEquals(fresh.beats, shorter.beats);
            assertEquals(fresh.phraseMs, shorter.phraseMs, 1e-10);
            assertNull(shorter.shortened(64));
        }
        assertNull(longCue.shortened(4));
        assertNull(longCue.shortened(22));
    }
}

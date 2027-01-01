// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

import ca.saboor.discs.audio.mix.MixFilter.Shape;
import org.junit.Test;
import static org.junit.Assert.*;

public class MixFilterTest {
    @Test public void bothAdaptersProduceTheSameSamplesWithOffsetsTogglesAndArbitraryPackets() {
        for (int rate : new int[] {44100,48000,96000,192000}) {
            for (boolean incoming : new boolean[] {false,true}) {
                MixFilter stereo = new MixFilter(rate), planar = new MixFilter(rate);
                float[][] pcm = new float[2][1001];
                for (int n = 0; n < 125; n++) {
                    Shape shape = Shape.at(n / 124.0, incoming, .92, n < 51 || n > 61);
                    int length = 1 + (n * 131 % 989);
                    stereo.prepare(shape);
                    float[][] ref = new float[2][1001];
                    pcm[0][0] = pcm[1][length + 3] = .456f;
                    for (int i = 3; i < 3 + length; i++) {
                        stereo.sample(pcm[0][i] = (float) Math.sin((n + 3) * i * .003),
                                pcm[1][i] = (float) Math.cos((n + 5) * i * .009));
                        ref[0][i] = stereo.left();
                        ref[1][i] = stereo.right();
                    }
                    planar.process(shape, pcm, 3, length);
                    assertEquals(.456f, pcm[0][0], 0);
                    assertEquals(.456f, pcm[1][length + 3], 0);
                    for (int i = 3; i < 3 + length; i++) {
                        assertEquals(ref[0][i], pcm[0][i], 0);
                        assertEquals(ref[1][i], pcm[1][i], 0);
                    }
                }
            }
        }
    }

    @Test public void bypassIsExactAndMonoKeepsItsCentre() {
        MixFilter dry = new MixFilter(48000);
        float[][] samples = {{-.1f,.2f,-.3f,.4f,1.1f}};
        float[] expected = samples[0].clone();
        dry.process(Shape.FLAT, samples, 0, 5);
        assertArrayEquals(expected, samples[0], 0);
        float[][] clean = {new float[4096]}, crowded = {new float[4096]};
        for (int i = 0; i < 4096; i++) clean[0][i] = crowded[0][i] = (float) (.8 * Math.sin(i * .08));
        dry.process(Shape.at(.55, true, 0, true), clean, 0, 4096);
        dry.reset();
        dry.process(Shape.at(.55, true, 1, true), crowded, 0, 4096);
        assertArrayEquals(clean[0], crowded[0], 0);
    }

    @Test public void aSeekOrReturnToBypassDiscardsFilterHistory() {
        MixFilter filter = new MixFilter(48000);
        Shape active = Shape.at(.1, true, 1, true);
        filter.prepare(active);
        filter.sample(Float.NaN, Float.POSITIVE_INFINITY);
        assertEquals(0, filter.left(), 0);
        assertEquals(0, filter.right(), 0);
        for (int i = 0; i < 6000; i++) filter.sample(.4f, .3f);
        filter.reset();
        filter.prepare(active);
        filter.sample(0, 0);
        assertEquals(0, filter.left(), 0);
        assertEquals(0, filter.right(), 0);
        filter.sample(1, 1);
        float[][] silence = new float[2][24000];
        filter.process(Shape.FLAT, silence, 0, 24000);
        float[][] clean = {{1.1f}, {-1.1f}};
        filter.process(Shape.FLAT, clean, 0, 1);
        assertEquals(1.1f, clean[0][0], 0);
        assertEquals(-1.1f, clean[1][0], 0);
        filter.process(active, new float[2][1], 0, 1);
        assertEquals(0, filter.left(), 0);
    }

    private static double rms(int hz, boolean incoming, boolean sweep) {
        MixFilter filter = new MixFilter(48000);
        filter.prepare(Shape.at(incoming ? .10 : .95, incoming, 0, sweep));
        double power = 0;
        for (int i = 0; i < 16000; i++) {
            float x = (float) (.5 * Math.sin(i * 2 * Math.PI * hz / 48000));
            filter.sample(x,-x);
            if (i >= 8000) power += filter.left() * filter.left();
        }
        return Math.sqrt(power / 8000);
    }

    @Test public void sweepKeepsTheDrySignalAndLeavesTheOppositeBandOpen() {
        for (boolean incoming : new boolean[] {false,true}) {
            int cut = incoming ? 60 : 9500, keep = incoming ? 4000 : 500;
            double ratio = rms(cut, incoming, true) / rms(cut, incoming, false);
            assertTrue(ratio > .54 && ratio < .72);
            assertTrue(rms(keep, incoming, true) > rms(keep, incoming, false) * .88);
        }
    }

    private static double response(Shape shape, int hz) {
        MixFilter filter = new MixFilter(48000);
        filter.prepare(shape);
        double power = 0;
        for (int i = 0; i < 24000; i++) {
            float tone = (float) (.5 * Math.sin(i * 2.0 * Math.PI * hz / 48000));
            filter.sample(tone, tone);
            if (i >= 12000) power += filter.left() * filter.left();
        }
        return Math.sqrt(power / 12000 * 8);
    }

    @Test public void midsFromEitherSongCanRideOverTheOtherBasslineWithOrWithoutTheSweep() {
        for (boolean sweep : new boolean[] {true, false}) {
            for (int beats : new int[] {32, 48, 64}) {
                for (boolean incoming : new boolean[] {false, true}) {
                    double t = incoming ? .36 : .64;
                    Shape mids = Shape.at(t, incoming, 0, sweep, beats);
                    Shape rhythm = Shape.at(t, !incoming, 0, sweep, beats);
                    assertEquals(0, mids.bass, 0);
                    assertEquals(1, rhythm.bass, 0);
                    assertTrue(response(mids, 60) < .34);
                    assertTrue(response(mids, 1000) > .92);
                    assertEquals(1, response(rhythm, 60), .001);
                    assertEquals(.5, MixRules.gains(t, true, 1, 1).incoming, 1e-10);
                }
            }
        }
    }

    @Test public void longHandoffsAreSymmetricAndNeverShareBassForMoreThanEightBeats() {
        for (int beats = 8; beats <= 64; beats += 4) {
            double last = 0;
            for (int i = 0; i <= 1024; i++) {
                double t = i / 1024.0;
                double bass = MixRules.bassIn(t, beats);
                assertTrue(bass >= last && bass <= 1);
                assertEquals(bass, 1 - MixRules.bassIn(1 - t, beats), 1e-12);
                if (Math.abs((t - .5) * beats) >= 4) assertEquals(t < .5 ? 0.0 : 1.0, bass, 1e-12);
                if (beats <= 24) assertEquals(MixRules.bassIn(t), bass, 1e-12);
                last = bass;
            }
        }
        assertSame(Shape.FLAT, Shape.at(Double.NaN, true, 1, true, 64));
        assertEquals(0, Shape.at(.2, true, Double.NaN, true, 48).cut, 0);
    }
}

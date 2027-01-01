// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverlapTest {
    @Test public void strongPairsGetLongerPhrasesAndClashesStayShort() {
        assertEquals(64, Overlap.preferredBeats(.96, 1.02, .94, .05, .8));
        assertEquals(48, Overlap.preferredBeats(.94, .9375, .5, 0, .5));
        assertEquals(32, Overlap.preferredBeats(.76, .94, .65, .10, .55));
        assertEquals(16, Overlap.preferredBeats(.65, .98, .85, .15, .80));
        assertEquals(16, Overlap.preferredBeats(.95, .98, .85, .15, .20));
        assertEquals(8, Overlap.preferredBeats(.96, 1, .1, 0, 1));
        assertEquals(8, Overlap.preferredBeats(.96, 1, 1, .5, 1));
        assertEquals(0, Overlap.preferredBeats(.54, 1, 1, 0, 1));
        assertEquals(0, Overlap.preferredBeats(.95, 0, 1, 0, 1));
    }

    @Test public void wholeBarsFitBothTracksAtAllSupportedTempos() {
        assertEquals(64, Overlap.fit(64, 500, Overlap.budget(180000, 180000)));
        assertEquals(16, Overlap.fit(64, 500, Overlap.budget(24000, 180000)));
        assertEquals(0, Overlap.fit(64, 500, Overlap.budget(180000, 11999)));
        assertEquals(0, Overlap.fit(64, Double.NaN, 30000));
        for (double ms = 265; ms <= 1200; ms += 3.75) {
            for (int budget = 0; budget < 45000; budget += 137) {
                int beats = Overlap.fit(64, ms, budget);
                assertTrue(beats == 0 || beats >= 8 && beats <= 64 && beats % 4 == 0);
                assertTrue(beats * ms <= Math.min(32000, budget));
                for (int n = beats; n > 0; n = Overlap.shorter(n)) {
                    assertTrue(Overlap.shorter(n) < n);
                    assertTrue(n >= 8 && n % 4 == 0);
                }
            }
        }
    }

    @Test public void gainsNeverBoostEitherDeckAndStayInRatioEvenAfterAnInterruptedFade() {
        for (boolean matched : new boolean[] {true,false}) {
            for (double start : new double[] {0, .2, .7, 1}) {
                for (double target : new double[] {.5, .8, 1}) {
                    for (int i = 0; i <= 1000; i++) {
                        double t = i / 1000.0;
                        double a = MixRules.fadePosition(t, matched) * Math.PI / 2;
                        double rawOut = start * Math.cos(a), rawIn = target * Math.sin(a);
                        MixRules.Gains gains = MixRules.gains(t, matched, start, target);
                        assertTrue(gains.outgoing >= 0 && gains.incoming >= 0);
                        assertTrue(gains.outgoing <= rawOut + 1e-12 && gains.incoming <= rawIn + 1e-12);
                        assertEquals(Math.min(1, rawOut + rawIn), gains.incoming + gains.outgoing, 1e-12);
                        assertEquals(gains.outgoing * rawIn, gains.incoming * rawOut, 1e-12);
                    }
                }
            }
        }
        MixRules.Gains half = MixRules.gains(.5, true, 1, 1);
        assertEquals(.5, half.incoming, 0);
        assertEquals(.5, half.outgoing, 0);
    }
}

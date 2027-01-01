// SPDX-License-Identifier: GPL-3.0-only
package app.voidhack.extension.applemusic.sing;

import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public final class MdxSignalTest {
    @Test public void silenceSkipsTheModelAndErasesItsLastWindow() {
        float[] input = new float[4096], output = new float[4096];
        Arrays.fill(input, .00003f);
        Arrays.fill(output, .7f);
        assertTrue(MdxSignal.silent(input,output));
        assertArrayEquals(new float[input.length],output,0);
        input[97] = .8f;
        assertFalse(MdxSignal.silent(input,output));
    }

    @Test public void shortSilentPassagesAreQuietWithSmoothBoundariesAndUnchangedStereoBalance() {
        float[] input = new float[2*44100], output = new float[input.length];
        Arrays.fill(input,.2f);
        Arrays.fill(input,20000,60000,0f);
        for (int i = 0; i < output.length; i += 2) {
            output[i] = .012f;
            output[i+1] = -.006f;
        }
        MdxSignal.suppressNoise(input,output);
        for (int i = 0; i < output.length; i += 2) {
            if (i < 18000 || i >= 62000) assertEquals(.012f,output[i],0);
            if (i > 22000 && i < 58000) assertEquals(0,output[i],0);
            assertEquals(-.5*output[i],output[i+1],0);
            if (i > 0) assertTrue(Math.abs(output[i] - output[i-2]) < .00005);
        }
    }
}

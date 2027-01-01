// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.RejectedExecutionException;
import org.junit.Test;
import static org.junit.Assert.*;

public final class StemStreamTest {
    private static final VocalModel CENTER = (pcm, out) -> {
        assertEquals(VocalModel.SAMPLES, pcm.length);
        for (int i = 0; i < pcm.length; i += 2) out[i] = out[i+1] = .5f * (pcm[i] + pcm[i+1]);
    };

    @Test public void autoComparesTheActualStemsOnceAndIgnoresOverallGain() {
        for (boolean outgoingVoice : new boolean[]{true,false}) {
            StemMix pair = new StemMix(StemMix.Mode.parse("AUTO"));
            StemStream a = new StemStream(24000, Runnable::run, CENTER);
            StemStream b = new StemStream(24000, Runnable::run, CENTER);
            pair.update(.5);
            for (int packet = 0; packet < 420; packet++) {
                a.prepare(pair.outgoing);
                b.prepare(pair.incoming);
                for (int i = 0; i < 480; i++) {
                    a.push(.05f, outgoingVoice ? .05f : -.05f);
                    b.push(.6f, outgoingVoice ? -.6f : .6f);
                }
            }
            StemMix.Mode expected = outgoingVoice ? StemMix.Mode.BEAT_FIRST : StemMix.Mode.VOCALS_FIRST;
            assertTrue(pair.active());
            assertEquals(expected, pair.order());
            pair.incoming.observe(outgoingVoice ? 1 : 0, outgoingVoice ? 0 : 1);
            assertEquals(expected, pair.order());
            assertEquals(.05f, a.left(), .001);
            assertEquals(.6f, b.left(), .001);
        }
    }

    @Test public void autoWaitsForBothEstimatesAndBreaksTiesConsistently() {
        StemMix pair = new StemMix(StemMix.Mode.AUTO);
        pair.incoming.observe(1, 1);
        assertEquals(StemMix.Mode.AUTO, pair.order());
        pair.outgoing.observe(1, 1);
        assertEquals(StemMix.Mode.VOCALS_FIRST, pair.order());
    }

    @Test public void explicitModesUseOppositeStemsWithSmoothEdges() {
        assertFalse(StemMix.eligible(StemMix.Mode.OFF, true, 32_000));
        assertFalse(StemMix.eligible(StemMix.Mode.VOCALS_FIRST, false, 32_000));
        assertFalse(StemMix.eligible(StemMix.Mode.BEAT_FIRST, true, 7999));
        assertTrue(StemMix.eligible(StemMix.Mode.BEAT_FIRST, true, 8000));
        assertFalse(StemMix.allowBeatLoop(StemMix.Mode.BEAT_FIRST));
        assertTrue(StemMix.allowBeatLoop(StemMix.Mode.VOCALS_FIRST));
        assertEquals(StemMix.Mode.OFF, StemMix.Mode.parse(null));
        assertEquals(StemMix.Mode.OFF, StemMix.Mode.parse("unknown"));
        assertEquals(StemMix.Mode.AUTO, StemMix.Mode.OFF.next());
        assertEquals(StemMix.Mode.VOCALS_FIRST, StemMix.Mode.AUTO.next());
        assertEquals(StemMix.Mode.BEAT_FIRST, StemMix.Mode.VOCALS_FIRST.next());
        assertEquals(StemMix.Mode.OFF, StemMix.Mode.BEAT_FIRST.next());
        for (StemMix.Mode mode : new StemMix.Mode[]{StemMix.Mode.VOCALS_FIRST, StemMix.Mode.BEAT_FIRST}) {
            double outgoing = 0, incoming = 1;
            for (int i = 0; i <= 1000; i++) {
                double t = i / 1000.0;
                double a = StemMix.isolation(t,mode,false), b = StemMix.isolation(t,mode,true);
                assertTrue(a >= outgoing && a <= 1);
                assertTrue(b <= incoming && b >= 0);
                assertEquals(0,StemMix.isolation(t, StemMix.Mode.OFF,true),0);
                if (i == 0) assertEquals(0,a,0);
                if (i == 1000) assertEquals(0,b,0);
                if (i >= 410) assertEquals(1,a,1e-12);
                if (i <= 530) assertEquals(1,b,1e-12);
                outgoing = a;
                incoming = b;
            }
        }
        assertEquals(.25, StemMix.sample(.75f,.25f,1),0);
        assertEquals(.5, StemMix.sample(.75f,.25f,-1),0);
        assertEquals(.75, StemMix.sample(.75f,Float.NaN,-1),0);
        assertEquals(1, StemMix.sample(.95f,-.2f,-1),0);
        assertEquals(0, StemMix.sample(Float.NaN,0,1),0);
        MixFilter.Shape shape = MixFilter.Shape.at(.34,true,1,true,48);
        assertSame(shape,shape.withStems(0));
        assertEquals(1,shape.withStems(1).bass,0);
        assertEquals(0,shape.withStems(1).cut,0);
    }

    @Test public void noInferenceWhenIdleAndEveryOriginalFrameSurvivesTheDrain() {
        for (int rate : new int[]{24000,32000,44100,48000,88200,96000,176400,192000}) {
            StemStream stream = new StemStream(rate, task -> fail("idle work"), CENTER);
            int n = (rate == 44100 || rate == 192000) ? 13*rate+1 : 54321;
            int rendered = 0;
            for (int i = 0; i < n; i++) {
                if (i % 613 == 0) stream.prepare(null);
                float a = (i % 199 - 99) / 128f;
                if (stream.push(a,-a)) {
                    assertEquals((rendered++ % 199 - 99) / 128f,stream.left(),0);
                    assertEquals(-stream.left(),stream.right(),0);
                }
            }
            assertEquals(n, rendered + stream.remaining());
            stream.finish();
            while (stream.drain()) {
                assertEquals((rendered++ % 199 - 99) / 128f,stream.left(),0);
                assertEquals(-stream.left(),stream.right(),0);
            }
            assertEquals(n,rendered);
            assertEquals(0,stream.remaining());
            assertFalse(stream.drain());
        }
        assertFalse(StemStream.supports(0));
        assertFalse(StemStream.supports(8000));
    }

    @Test public void independentDecksKeepPhaseThroughOverlappingWindowsAndSampleRateConversion() {
        for (int rate : new int[]{24000,44100,48000,96000,192000}) {
            for (StemMix.Mode mode : new StemMix.Mode[]{StemMix.Mode.VOCALS_FIRST,StemMix.Mode.BEAT_FIRST}) {
                StemMix link = new StemMix(mode);
                link.update(.5);
                StemStream a = new StemStream(rate,Runnable::run,CENTER);
                StemStream b = new StemStream(rate,Runnable::run,CENTER);
                int played = 0;
                for (int i = 0; i < 17*rate; i++) {
                    if (i % 953 == 0) { a.prepare(link.outgoing); b.prepare(link.incoming); }
                    float v = (float) (.31*Math.sin(i * (2*Math.PI*440/rate)));
                    float m = (float) (.18*Math.sin(i * (2*Math.PI*61/rate)));
                    boolean render = a.push(v+m,v-m);
                    assertEquals(render,b.push(v+m,v-m));
                    if (!render) continue;
                    if (played >= rate && played % 31 == 0) {
                        assertTrue("not active at " + played,link.active());
                        StemStream voice = mode == StemMix.Mode.VOCALS_FIRST ? b : a;
                        StemStream beat = mode == StemMix.Mode.VOCALS_FIRST ? a : b;
                        double x = .31*Math.sin(played * (2*Math.PI*440/rate));
                        double y = .18*Math.sin(played * (2*Math.PI*61/rate));
                        assertEquals(x,voice.left(),.001);
                        assertEquals(x,voice.right(),.001);
                        assertEquals(y,beat.left(),.001);
                        assertEquals(-y,beat.right(),.001);
                    }
                    played++;
                }
                link.stop();
                assertFalse(link.active());
                a.prepare(null); b.prepare(null);
                a.finish(); b.finish();
                while (a.drain()) {
                    assertTrue(b.drain());
                    if (played > 12*rate && played % 37 == 0) assertEquals(a.left(),b.left(),1e-5);
                    played++;
                }
                assertEquals(17*rate,played);
                assertFalse(b.drain());
            }
        }
    }

    @Test public void aLateResultCannotChangeAnotherTrackOrActivateOneDeckAlone() {
        ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        StemStream delayed = new StemStream(24000,jobs::add,CENTER);
        StemStream timely = new StemStream(24000,Runnable::run,CENTER);
        StemMix link = new StemMix(StemMix.Mode.VOCALS_FIRST);
        link.update(.4);
        for (int i = 0; i < 10*24000; i++) {
            if (i % 1024 == 0) { delayed.prepare(link.incoming); timely.prepare(link.outgoing); }
            delayed.push(.1f,.2f);
            if (timely.push(.1f,.2f)) {
                assertEquals(.1f,timely.left(),0);
                assertEquals(.2f,timely.right(),0);
            }
        }
        assertEquals(1,jobs.size());
        delayed.cancel();
        jobs.remove().run();
        assertFalse(link.active());
        assertEquals(0,delayed.remaining());
        timely.cancel();
    }

    @Test public void failedWorkersAndUnsafeEstimatesPreserveTheOriginal() {
        VocalModel[] failures = {
            (pcm,out) -> { throw new java.io.IOException(); },
            (pcm,out) -> out[0] = Float.NaN,
            (pcm,out) -> Arrays.fill(out, .95f)
        };
        for (VocalModel model : failures) {
            StemMix link = new StemMix(StemMix.Mode.VOCALS_FIRST);
            StemStream failed = new StemStream(24000,Runnable::run,model);
            StemStream refused = new StemStream(24000,task -> { throw new RejectedExecutionException(); },model);
            for (int i = 0; i < 24000*9; i++) {
                if (i % 100 == 0) { failed.prepare(link.outgoing); refused.prepare(link.incoming); }
                if (failed.push(.04f,.3f)) assertEquals(.04f,failed.left(),0);
                if (refused.push(.04f,.3f)) assertEquals(.3f,refused.right(),0);
            }
            assertTrue(failed.failed());
            assertTrue(refused.failed());
            assertFalse(link.ready());
        }
    }

    @Test public void theFirstEstimateStartsOnTheHandOffInsteadOfAnIdleGrid() {
        StemStream a = new StemStream(44100,Runnable::run,CENTER);
        StemStream b = new StemStream(44100,Runnable::run,CENTER);
        for (int i=0;i<44100*11+21900;i++) a.push(.25f,.125f);
        StemMix pair = new StemMix(StemMix.Mode.VOCALS_FIRST);
        pair.update(.4);
        for (int i=0;i<44100*8;i++) {
            if (i%441==0) {
                a.prepare(pair.outgoing);
                b.prepare(pair.incoming);
            }
            if (b.push(.25f,.125f)) a.push(.25f,.125f);
        }
        assertTrue(pair.active());
        assertEquals(.0625f,a.left(),.0001);
        assertEquals(.1875f,b.left(),.0001);
    }

    @Test public void doNotRunQueuedJobsFromAnInterruptedTransition() {
        ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        StemStream stream = new StemStream(44100,jobs::add,(input,out) -> fail("stale inference"));
        StemMix first = new StemMix(StemMix.Mode.VOCALS_FIRST);
        for (int i=0;i<7*44100;i++) {
            if (i%441==0) stream.prepare(first.outgoing);
            stream.push(.5f,.1f);
        }
        assertEquals(1,jobs.size());
        first.stop();
        assertTrue(first.stopped());
        jobs.remove().run();
        assertFalse(stream.failed());
        stream.prepare(null);
        StemMix second = new StemMix(StemMix.Mode.BEAT_FIRST);
        stream.prepare(second.incoming);
        assertEquals(1,jobs.size());
        stream.prepare(null);
        jobs.remove().run();
        assertFalse(stream.failed());
        assertFalse(second.ready());
    }

    @Test public void missingTheNextWindowFadesBothDecksBackToTheOriginal() {
        ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        StemStream a = new StemStream(44100,jobs::add,CENTER);
        StemStream b = new StemStream(44100,Runnable::run,CENTER);
        StemMix pair = new StemMix(StemMix.Mode.BEAT_FIRST);
        pair.update(.5);
        for (int i=0;i<13*44100;i++) {
            if (i%441==0) {
                a.prepare(pair.outgoing);
                b.prepare(pair.incoming);
                if (i<7*44100 && !jobs.isEmpty()) jobs.remove().run();
            }
            a.push(.3f,.1f);
            b.push(.3f,.1f);
            if (i==10*44100 || i==12*44100) assertTrue(pair.active());
        }
        assertFalse(pair.active());
        assertTrue(pair.stopped());
        assertEquals(.3f,a.left(),1e-6);
        assertEquals(.3f,b.left(),1e-6);
        assertFalse(a.failed());
        a.cancel();
        jobs.remove().run();
    }
}

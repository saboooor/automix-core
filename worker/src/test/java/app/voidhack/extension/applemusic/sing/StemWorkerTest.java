// SPDX-License-Identifier: GPL-3.0-only
package app.voidhack.extension.applemusic.sing;

import ca.saboor.discs.audio.mix.StemProtocol;
import ca.saboor.discs.audio.mix.VocalModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import org.junit.Assume;
import org.junit.Test;

import static org.junit.Assert.*;

public final class StemWorkerTest {
    @Test public void pipeCarriesExactStereoWindowsWithoutLeakingTheLastResponse() throws Exception {
        StemProtocol wire = new StemProtocol();
        ByteArrayOutputStream request = new ByteArrayOutputStream(), response = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(request);
        float[] signal = new float[VocalModel.SAMPLES];
        for (int i = 0; i < signal.length; i++) signal[i] = (i % 101 - 50) / 100f;
        wire.write(out, StemProtocol.SEPARATE, signal);
        wire.write(out, StemProtocol.SEPARATE, new float[signal.length]);
        out.writeInt(StemProtocol.STOP);
        assertEquals(0, request.toByteArray()[4]);
        assertEquals(0xbf, request.toByteArray()[7] & 255); // -0.5 in little-endian
        StemWorker.run((input, vocals) -> System.arraycopy(input,0,vocals,0,input.length),
                new DataInputStream(new ByteArrayInputStream(request.toByteArray())),new DataOutputStream(response));
        DataInputStream result = new DataInputStream(new ByteArrayInputStream(response.toByteArray()));
        assertEquals(StemProtocol.READY,result.readInt());
        assertEquals(StemProtocol.OK,result.readInt());
        float[] recovered = new float[VocalModel.SAMPLES];
        wire.read(result,recovered);
        assertArrayEquals(signal,recovered,0);
        assertEquals(StemProtocol.OK,result.readInt());
        wire.read(result,recovered);
        assertArrayEquals(new float[signal.length],recovered,0);
        assertEquals(-1,result.read());
    }

    @Test public void unknownAndTruncatedWindowsNeverRunInference() throws Exception {
        for (int command : new int[]{999,StemProtocol.SEPARATE}) {
            ByteArrayOutputStream request = new ByteArrayOutputStream();
            new DataOutputStream(request).writeInt(command);
            IOException error = assertThrows(IOException.class, () -> StemWorker.run((input,vocals) -> fail(),
                    new DataInputStream(new ByteArrayInputStream(request.toByteArray())),
                    new DataOutputStream(new ByteArrayOutputStream())));
            assertEquals(command == StemProtocol.SEPARATE, error instanceof EOFException);
        }
        assertThrows(IllegalArgumentException.class, () -> new StemProtocol().write(
                new DataOutputStream(new ByteArrayOutputStream()),StemProtocol.SEPARATE,new float[1]));
    }

    @Test public void refusesInvalidLocalFilesBeforeOpeningARuntime() throws Exception {
        Path path = Files.createTempDirectory("automix-invalid");
        try {
            Files.write(path.resolve("onnxruntime.jar"),new byte[]{1,2,3});
            IOException error = assertThrows(IOException.class, () -> WorkerFiles.verify(path));
            assertTrue(error.getMessage().contains("onnxruntime"));
        } finally {
            Files.deleteIfExists(path.resolve("onnxruntime.jar"));
            Files.delete(path);
        }
    }

    @Test public void verifiedModelProvidesFiniteTimeAlignedEstimates() throws Exception {
        String configured = System.getenv("AUTOMIX_MODEL");
        Assume.assumeTrue(configured != null && !configured.isEmpty());
        Path model = Path.of(configured);
        assertEquals(VocalModel.MODEL_BYTES,Files.size(model));
        assertEquals(VocalModel.SHA256,HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(model))));
        assertEquals(MdxSpectrum.FRAMES,VocalModel.FRAMES);
        try (CpuSeparator separator = new CpuSeparator(model,2)) {
            float[] input = new float[VocalModel.SAMPLES], vocals = new float[input.length];
            for (int frame = 0; frame < VocalModel.FRAMES; frame++) {
                double t = (double)frame / VocalModel.RATE;
                float pulse = (float)(.23 * Math.sin(t * 2*Math.PI*72) * Math.exp(-12 * (t % .5)));
                float center = (float)(.14 * Math.sin(2*Math.PI*165*t + 3*Math.sin(23*t)));
                input[frame*2] = center+pulse;
                input[frame*2+1] = center-pulse;
            }
            separator.separate(input,vocals);
            double energy=0, residual=0, total=0;
            for (int i = 0; i < input.length; i++) {
                assertTrue(Float.isFinite(vocals[i]));
                energy += vocals[i]*vocals[i];
                total += input[i]*input[i];
                residual += (input[i]-vocals[i])*(input[i]-vocals[i]);
            }
            assertTrue(energy>1e-6 && residual>1e-6 && energy<4*total);
            Arrays.fill(input,0);
            separator.separate(input,vocals);
            for (float v : vocals) assertEquals(0,v,1e-5);
        }
    }
}

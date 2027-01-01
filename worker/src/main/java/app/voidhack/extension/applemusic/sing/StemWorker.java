// SPDX-License-Identifier: GPL-3.0-only
package app.voidhack.extension.applemusic.sing;

import ca.saboor.discs.audio.mix.StemProtocol;
import ca.saboor.discs.audio.mix.VocalModel;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Path;

/** Standalone process. The plugin never loads an inference provider into its own JVM. */
public final class StemWorker {
    private StemWorker() {}

    public static void main(String[] args) throws Exception {
        Path jar = Path.of(StemWorker.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (args.length == 2 && args[0].equals("install")) {
            WorkerFiles.install(jar, Path.of(args[1]).toAbsolutePath());
            return;
        }
        if (args.length != 1 || !args[0].equals("serve")) {
            System.err.println("Usage: java -jar automix-stem-worker.jar install <server plugin data directory>/automix-stems");
            System.exit(2);
        }
        Path directory = jar.getParent();
        WorkerFiles.verify(directory);
        int threads = Math.min(2, Math.max(1, Runtime.getRuntime().availableProcessors()));
        try (CpuSeparator separator = new CpuSeparator(directory.resolve(VocalModel.FILE), threads)) {
            run(separator, new DataInputStream(System.in), new DataOutputStream(System.out));
        }
    }

    static void run(VocalModel model, DataInputStream in, DataOutputStream out) throws Exception {
        StemProtocol wire = new StemProtocol();
        float[] input = new float[VocalModel.SAMPLES], vocals = new float[VocalModel.SAMPLES];
        out.writeInt(StemProtocol.READY);
        out.flush();
        while (true) {
            int command;
            try { command = in.readInt(); } catch (EOFException closed) { return; }
            if (command == StemProtocol.STOP) return;
            if (command != StemProtocol.SEPARATE) throw new IOException("Unknown stem request");
            wire.read(in, input);
            model.separate(input, vocals);
            wire.write(out, StemProtocol.OK, vocals);
        }
    }
}

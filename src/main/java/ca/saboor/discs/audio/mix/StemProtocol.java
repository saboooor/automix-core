// SPDX-License-Identifier: MIT
package ca.saboor.discs.audio.mix;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Fixed size, one request at a time. Runs over local process pipes, never on the network. */
public final class StemProtocol {
    public static final int READY = 0x414D5801; // AMX, version 1
    public static final int SEPARATE = 1;
    public static final int OK = 2;
    public static final int STOP = 3;
    private final byte[] data = new byte[VocalModel.SAMPLES * 4];
    private final FloatBuffer values = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();

    public void write(DataOutputStream out, int command, float[] samples) throws IOException {
        if (samples.length != VocalModel.SAMPLES) throw new IllegalArgumentException("Invalid window");
        values.clear();
        values.put(samples);
        out.writeInt(command);
        out.write(data);
        out.flush();
    }

    public void read(DataInputStream in, float[] samples) throws IOException {
        if (samples.length != VocalModel.SAMPLES) throw new IllegalArgumentException("Invalid window");
        in.readFully(data);
        values.clear();
        values.get(samples);
    }
}

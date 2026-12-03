import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import dhj.embeddedt.embeddium.impl.shadow.joml.Matrix4f;
import dhj.embeddedt.embeddium.impl.shadow.joml.Vector3f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.COLOR_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.NORMAL_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_Y_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;

/** Exercises optional numeric implementations from the assembled distribution. */
public final class DistributedNumericKernelsProbe {
    public static void main(String[] arguments) {
        boolean expectedVector = Boolean.parseBoolean(arguments[0]);
        if (NumericKernels.isVectorized() != expectedVector) {
            throw new AssertionError("Incorrect numeric implementation selection");
        }
        int count = 29;
        int[] normals = {0x00007f, 0x000081, 0x007f00, 0x008100, 0x7f0000, 0x810000};
        int[] source = new int[count * VERTEX_SIZE];
        for (int i = 0; i < count; i++) {
            source[i * VERTEX_SIZE] = Float.floatToIntBits(i * .25f);
            source[i * VERTEX_SIZE + 1] = Float.floatToIntBits(i * -.5f);
            source[i * VERTEX_SIZE + 2] = Float.floatToIntBits(i * .125f);
            source[i * VERTEX_SIZE + COLOR_INDEX] = -1;
            source[i * VERTEX_SIZE + TEX_X_INDEX] = Float.floatToIntBits(i * .03125f);
            source[i * VERTEX_SIZE + TEX_Y_INDEX] = Float.floatToIntBits(i * .015625f);
            source[i * VERTEX_SIZE + NORMAL_INDEX] = normals[i % normals.length];
        }
        ByteBuffer vertices = ByteBuffer.allocateDirect(count * 36 + 32).order(ByteOrder.nativeOrder());
        for (int i = 0; i < vertices.capacity(); i++) vertices.put(i, (byte) 0x5a);
        vertices.position(3).limit(vertices.capacity() - 1);
        NumericBuffer vertexView = NumericKernels.buffer();
        vertexView.bind(vertices);
        NumericKernels.vertices().writeBatchVertices(vertexView, 8, source, count,
            new Matrix4f().translate(.25f, -.5f, 1.5f), new Vector3f(), 0xff883322, 0x00800040, null, true);
        if (vertices.position() != 3 || vertices.limit() != vertices.capacity() - 1) {
            throw new AssertionError("Numeric write changed the caller's buffer range");
        }
        for (int i = 0; i < count; i++) {
            int offset = 8 + i * 36;
            if (vertices.getFloat(offset) != i * .25f + .25f
                || vertices.getFloat(offset + 4) != i * -.5f - .5f
                || vertices.getFloat(offset + 8) != i * .125f + 1.5f
                || vertices.getInt(offset + 12) != 0xff883322
                || vertices.getFloat(offset + 24) != 64f
                || vertices.getFloat(offset + 28) != 128f) {
                throw new AssertionError("Incorrect transformed vertex at " + i);
            }
        }
        if (vertices.get(7) != (byte) 0x5a || vertices.get(8 + count * 36) != (byte) 0x5a) {
            throw new AssertionError("Numeric write exceeded its output range");
        }
        byte[] original = new byte[count * 36];
        for (int i = 0; i < original.length; i++) original[i] = vertices.get(8 + i);
        NumericKernels.vertices().writeBatchVertices(vertexView, 8, source, count,
            new Matrix4f().translate(.25f, -.5f, 1.5f), new Vector3f(), 0xff883322, 0x00800040, null, true, true);
        for (int i = 0; i < original.length; i++) {
            if (vertices.get(8 + i) != original[i]) {
                throw new AssertionError("Producer metadata changed a vertex byte at " + i);
            }
        }
        if (vertices.position() != 3 || vertices.limit() != vertices.capacity() - 1
            || vertices.get(7) != (byte) 0x5a || vertices.get(8 + count * 36) != (byte) 0x5a) {
            throw new AssertionError("Producer metadata write changed the output range");
        }
        ByteBuffer pixels = ByteBuffer.allocateDirect(4 * 37 + 16);
        ByteBuffer converted = ByteBuffer.allocateDirect(pixels.capacity());
        for (int i = 0; i < pixels.capacity(); i++) pixels.put(i, (byte) (i * 17 + 3));
        pixels.position(2);
        converted.position(1);
        NumericBuffer inputView = NumericKernels.buffer();
        NumericBuffer outputView = NumericKernels.buffer();
        inputView.bind(pixels);
        outputView.bind(converted);
        NumericKernels.pixels().swapRedBlue(inputView, 4, 4 * 37, outputView, 8, 37, 1);
        for (int i = 0; i < 37; i++) {
            int input = 4 + i * 4;
            int output = 8 + i * 4;
            if (converted.get(output) != pixels.get(input + 2)
                || converted.get(output + 1) != pixels.get(input + 1)
                || converted.get(output + 2) != pixels.get(input)
                || converted.get(output + 3) != pixels.get(input + 3)) {
                throw new AssertionError("Incorrect pixel conversion at " + i);
            }
        }
        if (pixels.position() != 2 || converted.position() != 1) {
            throw new AssertionError("Pixel conversion changed buffer positions");
        }
        vertexView.clear();
        inputView.clear();
        outputView.clear();
        System.out.println("numeric-distribution java=" + System.getProperty("java.version")
            + " vector=" + NumericKernels.isVectorized() + " bits=" + NumericKernels.vectorBits());
    }
}

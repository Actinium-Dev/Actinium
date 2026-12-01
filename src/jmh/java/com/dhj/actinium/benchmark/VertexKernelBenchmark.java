package com.dhj.actinium.benchmark;

import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import com.gtnewhorizons.angelica.glsm.numeric.VertexKernel;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.VertexTransform;
import net.coderbot.batchedentityrendering.impl.BatchVertexFormats;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.TimeUnit;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.COLOR_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.LIGHT_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.NORMAL_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_Y_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.Y_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.Z_INDEX;

/** Measures the complete packed-vertex calculation and direct-buffer output used by software batches. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
public class VertexKernelBenchmark {
    @Param({"4", "24", "97", "1024"})
    public int vertices;

    @Param({"plain", "transformed"})
    public String attributes;

    private VertexKernel kernel;
    private int[] source;
    private TemplateBuffer template;
    private ByteBuffer destination;
    private long destinationAddress;
    private final NumericBuffer destinationView = NumericKernels.buffer();
    private final Matrix4f pose = new Matrix4f();
    private final Vector3f scratch = new Vector3f();
    private Matrix4f texture;
    private int color;
    private int outputEnd;

    @Setup(Level.Trial)
    public void prepare() {
        kernel = NumericKernels.vertices();
        boolean transformed = attributes.equals("transformed");
        pose.identity().translate(1.25f, -3.5f, 7.75f).rotateXYZ(0.3f, 0.8f, -0.5f).scale(0.8f, 1.4f, 0.6f);
        texture = transformed ? new Matrix4f().translation(0.2f, -0.3f, 0.0f).scale(0.7f, 0.9f, 1.0f) : null;
        color = transformed ? 0xB39CE17A : -1;
        source = new int[vertices * VERTEX_SIZE];
        for (int vertex = 0; vertex < vertices; vertex++) {
            int base = vertex * VERTEX_SIZE;
            source[base + X_INDEX] = Float.floatToRawIntBits((vertex % 7 - 3) * 0.13f);
            source[base + Y_INDEX] = Float.floatToRawIntBits((vertex % 5 - 2) * 0.17f);
            source[base + Z_INDEX] = Float.floatToRawIntBits((vertex % 11 - 5) * 0.07f);
            source[base + COLOR_INDEX] = transformed ? 0xC98EB6F2 + vertex % 11 : -1;
            source[base + TEX_X_INDEX] = Float.floatToRawIntBits((vertex % 17) / 16.0f);
            source[base + TEX_Y_INDEX] = Float.floatToRawIntBits((vertex % 13) / 12.0f);
            source[base + LIGHT_INDEX] = 0x00C000A0;
            source[base + NORMAL_INDEX] = transformed ? switch (vertex % 3) {
                case 0 -> 0x00007F;
                case 1 -> 0x007F00;
                default -> 0x7F0000;
            } : 0x007F00;
        }
        outputEnd = 16 + vertices * 36;
        destination = ByteBuffer.allocateDirect(outputEnd + 16).order(ByteOrder.nativeOrder());
        destination.position(16).limit(outputEnd);
        destinationAddress = memAddress0(destination) + 16;
        template = new TemplateBuffer(source, vertices, GL11.GL_QUADS);
        destinationView.bind(destination);
        System.out.println("numeric-benchmark vector=" + NumericKernels.isVectorized()
            + " vectorBits=" + NumericKernels.vectorBits() + " vertices=" + vertices + " attributes=" + attributes);
        System.out.println("numeric-benchmark joml=" + Matrix4f.class.getResource("Matrix4f.class"));
    }

    @Benchmark
    public long transformAndWrite() {
        destinationView.bind(destination);
        kernel.writeBatchVertices(destinationView, 16, source, vertices, pose, scratch, color, 0x00E000B0, texture, true);
        return destination.getLong(16) ^ destination.getLong(outputEnd - Long.BYTES);
    }

    @Benchmark
    public long legacyTransformAndWrite() {
        VertexTransform.writeInstance(destinationAddress, BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL,
            template, pose, scratch, color, 0x00E000B0, texture);
        return destination.getLong(16) ^ destination.getLong(outputEnd - Long.BYTES);
    }

    @Benchmark
    public long productionTransformAndWrite() {
        destinationView.bind(destination);
        VertexTransform.writeInstance(destinationView, 16, BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL,
            template, pose, scratch, color, 0x00E000B0, texture);
        return destination.getLong(16) ^ destination.getLong(outputEnd - Long.BYTES);
    }
}

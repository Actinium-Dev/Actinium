package com.dhj.actinium.render.particles;

import com.dhj.actinium.mixinterface.features.iris.ParticleVertexRange;
import com.dhj.actinium.render.vertex.FastVertexLayout;
import com.dhj.actinium.render.vertex.VertexWriter;
import com.dhj.actinium.render.vertex.VertexWriters;
import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import dhj.embeddedt.embeddium.api.shader.buffer.VanillaQuadContext;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.launch.MixinTweaker;
import org.spongepowered.asm.service.clean.ICleanMixinService;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ParticleBufferRewindTest {
    @Test
    void rewindsAnOutlandsBufferWithTheProductionMixins(@TempDir Path directory) throws Exception {
        Path arguments = directory.resolve("java.args");
        Path cleanMix = Path.of(ICleanMixinService.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path host = Path.of(BufferBuilder.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        // Foundation must discover the host's CleanMix service before any copy bundled with a test mod.
        String testClasspath = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
            .map(entry -> Path.of(entry).toAbsolutePath().normalize().toString()).collect(Collectors.joining(File.pathSeparator));
        String classpath = cleanMix + File.pathSeparator + host + File.pathSeparator + testClasspath;
        Files.write(arguments, List.of("-Dfoundation.loadsall=true", "-Doutlands.install=false", "-Djava.awt.headless=true",
            "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
            "-cp", "\"" + classpath.replace('\\', '/') + "\"",
            "top.outlands.foundation.boot.Foundation", "--tweakClass", Tweaker.class.getName(),
            "--gameDir", ".", "--mixin", "particle-buffer-rewind.mixins.json"));
        Path output = directory.resolve("output.log");
        Process process = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "@" + arguments)
            .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            boolean finished = process.waitFor(60, TimeUnit.SECONDS);
            if (!finished) process.destroyForcibly().waitFor();
            String diagnostics = new String(Files.readAllBytes(output), StandardCharsets.UTF_8);
            assertTrue(finished, "Particle buffer test VM timed out:\n" + diagnostics);
            assertEquals(0, process.exitValue(), diagnostics);
            assertTrue(Files.exists(directory.resolve("rewind.ok")), "Probe did not finish:\n" + diagnostics);
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }

    /** Selects a buffer-only entry point after the loader applies the test's two production mixins. */
    public static class Tweaker extends MixinTweaker {
        static {
            FMLLaunchHandler.setSide(Side.CLIENT);
            Launch.blackboard.put("forgeLaunchArgs", Map.of());
        }

        @Override
        public String getLaunchTarget() {
            return Probe.class.getName();
        }
    }

    public static class Probe {
        public static void main(String[] args) throws IOException {
            int stride = DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP.getSize();
            // Forge reserves one extra vertex on a bulk write. Three quads and that vertex fit exactly.
            BufferBuilder run = new BufferBuilder((3 * 4 + 1) * stride / Integer.BYTES);
            ParticleVertexRange range = (ParticleVertexRange) run;
            run.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
            writeQuad(run, 10);
            int first = run.getVertexCount();
            int[] prefix = run.getVertexState().getRawBuffer();
            run.addVertexData(prefix);
            run.putBulkData(ByteBuffer.allocate(4 * stride));
            assertTrue(range.actinium$canRewindParticleVertices());
            range.actinium$rewindParticleVertices(first);
            assertEquals(first, run.getVertexCount());
            ByteBuffer storage = run.getByteBuffer();
            assertEquals(first * stride, storage.position());
            run.addVertexData(new int[2 * prefix.length]);
            assertSame(storage, run.getByteBuffer(), "The rewound int view has room for two more quads");
            range.actinium$rewindParticleVertices(first);
            assertArrayEquals(prefix, run.getVertexState().getRawBuffer());
            run.pos(999, 999, 999);
            range.actinium$rewindParticleVertices(first);
            writeQuad(run, 20);
            run.finishDrawing();
            assertEquals(2 * first * stride, run.getByteBuffer().remaining());
            assertEquals(20f, run.getByteBuffer().getFloat(first * stride));
            assertEquals(0f, run.getByteBuffer().getFloat(first * stride + 12));
            assertEquals(11, run.getByteBuffer().get(first * stride + 20));
            assertFalse(range.actinium$canRewindParticleVertices());

            run.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
            BufferBuilderExtension extension = (BufferBuilderExtension) run;
            VanillaQuadContext context = new VanillaQuadContext(1, 2, 3, 4, (short) 0, (byte) 0);
            extension.actinium$setActiveQuadContext(context);
            assertFalse(range.actinium$canRewindParticleVertices());
            run.addVertexData(prefix);
            extension.actinium$setActiveQuadContext(null);
            assertFalse(range.actinium$canRewindParticleVertices());
            assertThrows(IllegalStateException.class, () -> range.actinium$rewindParticleVertices(0));
            assertEquals(List.of(context), extension.actinium$copyQuadContexts());
            assertArrayEquals(prefix, run.getVertexState().getRawBuffer());
            run.finishDrawing();

            run.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION);
            assertFalse(range.actinium$canRewindParticleVertices());
            assertThrows(IllegalStateException.class, () -> range.actinium$rewindParticleVertices(0));
            run.finishDrawing();
            verifyWriterSelection();
            Files.createFile(Path.of("rewind.ok"));
        }

        private static void verifyWriterSelection() {
            final BufferBuilder buffer = new BufferBuilder(4096);
            final VertexFormat mutable = new VertexFormat();
            final VertexFormatElement.EnumType[] types = VertexFormatElement.EnumType.values();
            for (int type = 0; type < types.length; type++) {
                mutable.clear();
                mutable.addElement(new VertexFormatElement(0, types[type], VertexFormatElement.EnumUsage.POSITION, 3));
                mutable.addElement(DefaultVertexFormats.PADDING_1B);
                mutable.addElement(new VertexFormatElement(0, types[(type + 1) % types.length], VertexFormatElement.EnumUsage.COLOR, 4));
                mutable.addElement(new VertexFormatElement(0, types[(type + 2) % types.length], VertexFormatElement.EnumUsage.UV, 2));
                mutable.addElement(new VertexFormatElement(1, types[(type + 3) % types.length], VertexFormatElement.EnumUsage.UV, 2));
                mutable.addElement(new VertexFormatElement(0, types[(type + 4) % types.length], VertexFormatElement.EnumUsage.NORMAL, 3));
                mutable.addElement(DefaultVertexFormats.PADDING_1B);
                while ((mutable.getSize() & 3) != 0) {
                    mutable.addElement(DefaultVertexFormats.PADDING_1B);
                }
                verifyEncodedVertices(buffer, mutable);
                verifyEncodedVertices(buffer, new VertexFormat(mutable));
            }
        }

        private static void verifyEncodedVertices(BufferBuilder buffer, VertexFormat format) {
            final FastVertexLayout layout = (FastVertexLayout) format;
            final VertexWriter[] writers = layout.actinium$writers();
            for (int element = 0; element < format.getElementCount(); element++) {
                assertSame(VertexWriters.forType(format.getElement(element).getType()), writers[element]);
            }
            final ByteBuffer actual = buffer.getByteBuffer();
            actual.clear();
            for (int index = 0; index < actual.capacity(); index++) actual.put(index, (byte) 0);
            final ByteBuffer expected = ByteBuffer.allocateDirect(2 * format.getSize()).order(ByteOrder.nativeOrder());
            buffer.setTranslation(0.75, -1.25, 0.5);
            buffer.begin(GL11.GL_POINTS, format);
            for (int vertex = 0; vertex < 2; vertex++) {
                buffer.pos(2.25 + vertex, -3.5, 9.25).color(17, 66, 143, 213).tex(-0.375, 0.625)
                    .lightmap(240, 16).normal(0.25f, -0.5f, 0.75f).endVertex();
                final long base = memAddress0(expected) + (long) vertex * format.getSize();
                final int[] offsets = layout.actinium$offsets();
                VertexWriters.forType(format.getElement(0).getType()).writePosition(base + offsets[0],
                    2.25 + vertex, -3.5, 9.25, 0.75, -1.25, 0.5);
                VertexWriters.forType(format.getElement(2).getType()).writeColor(base + offsets[2], 17, 66, 143, 213);
                VertexWriters.forType(format.getElement(3).getType()).writeTexCoord(base + offsets[3], -0.375, 0.625);
                VertexWriters.forType(format.getElement(4).getType()).writeLightmap(base + offsets[4], 240, 16);
                VertexWriters.forType(format.getElement(5).getType()).writeNormal(base + offsets[5], 0.25f, -0.5f, 0.75f);
            }
            buffer.finishDrawing();
            final byte[] expectedBytes = new byte[expected.capacity()];
            final byte[] actualBytes = new byte[expected.capacity()];
            expected.get(0, expectedBytes);
            actual.get(0, actualBytes);
            assertArrayEquals(expectedBytes, actualBytes, format.toString());
        }

        private static void writeQuad(BufferBuilder run, int x) {
            for (int i = 0; i < 4; i++) {
                run.pos(x, i, 0).tex(i & 1, i >> 1).color(11, 12, 13, 255).lightmap(240, 16).endVertex();
            }
        }
    }
}

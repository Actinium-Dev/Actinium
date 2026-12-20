package com.dhj.actinium.render.terrain.compile;

import com.dhj.actinium.test.launch.ChunkBufferRecoveryTweaker;
import com.dhj.actinium.test.launch.MixinProbeRunner;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class ChunkBufferRecoveryTest {
    @Test
    void clientResetLeavesAnInFlightMeshForItsOwnerToFinish(@TempDir Path directory) throws Exception {
        MixinProbeRunner.run(directory, ChunkBufferRecoveryTweaker.class, "chunk-recovery.ok",
            "mixins.actinium.loliasm.json");
    }

    // Run in Foundation so the production Mixin, including its target and method name, is exercised.
    public static void main(String[] args) throws Exception {
        List<BufferBuilder> registered = new ArrayList<>();
        ClientBuffer client = new ClientBuffer(registered);
        WorkerBuffer worker = new WorkerBuffer(registered);
        client.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        worker.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);

        // LoliASM resets drawing buffers before unloading the world and stopping mesh workers.
        registered.forEach(BufferBuilder::finishDrawing);
        assertThrows(IllegalStateException.class, client::finishDrawing);
        worker.finishDrawing();
        assertEquals(List.of(client), registered);
        Files.writeString(Path.of("chunk-recovery.ok"), "passed");
    }

    @Test
    void vanillaWorkerHasNoRegistrationOverride() {
        assertThrows(NoSuchMethodException.class, () -> ChunkBufferBuilder.class.getDeclaredMethod("register"));
        List<BufferBuilder> registered = new ArrayList<>();
        WorkerBuffer worker = new WorkerBuffer(registered);
        assertEquals(List.of(worker), registered);
    }

    // Model the interface introduced into BufferBuilder at runtime, including virtual dispatch
    // during construction. No LoliASM classes are required on the ordinary Forge test classpath.
    private interface RecoveryParticipant {
        List<BufferBuilder> registry();
        default void register() { registry().add((BufferBuilder) this); }
    }

    private static final class ClientBuffer extends BufferBuilder implements RecoveryParticipant {
        private final List<BufferBuilder> registry;

        ClientBuffer(List<BufferBuilder> registry) {
            super(64);
            this.registry = registry;
            register();
        }

        public List<BufferBuilder> registry() { return registry; }
    }

    private static final class WorkerBuffer extends ChunkBufferBuilder implements RecoveryParticipant {
        private final List<BufferBuilder> registry;

        WorkerBuffer(List<BufferBuilder> registry) {
            super(64, null, BlockRenderLayer.SOLID);
            this.registry = registry;
            register();
        }

        public List<BufferBuilder> registry() { return registry; }
    }
}

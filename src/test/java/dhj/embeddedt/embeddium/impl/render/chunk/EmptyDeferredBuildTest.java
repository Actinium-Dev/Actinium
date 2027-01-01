package dhj.embeddedt.embeddium.impl.render.chunk;

import com.dhj.actinium.compat.componentmodelhider.ComponentModelHiderCompat;
import com.dhj.actinium.render.terrain.compile.VintageChunkBuildContext;
import com.dhj.actinium.render.terrain.compile.pipeline.VintageBlockRenderer;
import com.dhj.actinium.render.terrain.compile.task.ChunkBuilderMeshingTask;
import com.dhj.actinium.render.terrain.deferred.DeferredMeshScheduler;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.world.WorldSlice;
import com.dhj.actinium.world.cloned.ChunkRenderContext;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildBuffers;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkBuilder;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.VisibilityEncoding;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.CompactChunkVertex;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.math.BlockPos;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import zone.rong.mixinbooter.service.ModDiscoverer;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class EmptyDeferredBuildTest {
    @BeforeAll
    static void bootstrapRegistries() {
        Bootstrap.register();
        try (var mods = mockStatic(ModDiscoverer.class)) {
            mods.when(() -> ModDiscoverer.isModPresent(anyString())).thenReturn(false);
            assertFalse(ComponentModelHiderCompat.IS_LOADED);
        }
    }

    @Test
    void anAirOnlyMaskCompletesOnTheOriginalBuild() {
        try (var fixture = new Fixture(Blocks.AIR.getDefaultState())) {
            ChunkBuildOutput output = fixture.execute();
            assertNotNull(output);
            try {
                assertSame(fixture.task.captureSection(), output.render);
                assertTrue(output.meshes.isEmpty());
                assertEquals(VisibilityEncoding.EVERYTHING, output.info.visibilityData);
                assertFalse(fixture.task.captureDeferred());
                fixture.assertOriginalBuildRetainedSnapshot();
            } finally {
                output.delete();
            }
        }
    }

    @Test
    void directCompletionKeepsGeometryProducedBeforeTheEmptyCapture() {
        try (var fixture = new Fixture(Blocks.AIR.getDefaultState())) {
            var vertexType = new CompactChunkVertex() {
                @Override
                public ChunkVertexEncoder createEncoder() {
                    int stride = getVertexFormat().getStride();
                    int colorOffset = getVertexFormat().getAttribute("a_Color").getPointer();
                    return (ptr, material, vertex, sectionIndex) -> {
                        MemoryUtilities.memSet(ptr, 0, stride);
                        MemoryUtilities.memPutInt(ptr + colorOffset, vertex.color);
                        return ptr + stride;
                    };
                }
            };
            int color = 0xFF336699;
            int colorOffset = vertexType.getVertexFormat().getAttribute("a_Color").getPointer();
            var pass = TerrainRenderPass.builder().name("test_solid")
                    .primitiveType(QuadPrimitiveType.TRIANGULATED)
                    .vertexType(vertexType).build();
            var material = new Material(pass, AlphaCutoffParameter.ZERO, false);
            doAnswer(call -> {
                ChunkBuildBuffers buffers = call.getArgument(0);
                var vertices = ChunkVertexEncoder.Vertex.uninitializedQuad();
                vertices[1].x = 1;
                vertices[2].x = vertices[2].y = vertices[3].y = 1;
                vertices[0].color = color;
                buffers.get(material).getVertexBuffer(ModelQuadFacing.UNASSIGNED).push(vertices, material);
                return null;
            }).when(fixture.context).convertVanillaDataToCeleritasData(any(ChunkBuildBuffers.class));

            ChunkBuildOutput output = fixture.execute();
            assertNotNull(output);
            try {
                fixture.assertOriginalBuildRetainedSnapshot();
                assertTrue(output.info.hasBlockGeometry);
                var vertexBuffer = output.meshes.get(pass).vertexBuffer();
                assertEquals(pass.bytesPerPrimitive(), vertexBuffer.getLength());
                assertEquals(color, vertexBuffer.getDirectBuffer().getInt(colorOffset));
            } finally {
                output.delete();
            }
        }
    }

    @Test
    void aHiddenDeferredTileHostStillParticipatesInTheOriginalTileScan() {
        try (var fixture = new Fixture(Blocks.CHEST.getDefaultState());
             var hider = mockStatic(ComponentModelHiderCompat.class)) {
            hider.when(() -> ComponentModelHiderCompat.isHidden(any(BlockPos.class))).thenReturn(true);
            ChunkBuildOutput output = fixture.execute();
            assertNotNull(output);
            try {
                verify(fixture.slice).getTileEntity(any(BlockPos.class));
                assertTrue(output.meshes.isEmpty());
                assertFalse(fixture.task.captureDeferred());
                fixture.assertOriginalBuildRetainedSnapshot();
            } finally {
                output.delete();
            }
        }
    }

    @Test
    void cancellationAfterTheScanReturnsTheBorrowedScratchWithoutCapturing() {
        try (var fixture = new Fixture(Blocks.AIR.getDefaultState())) {
            doAnswer(call -> {
                fixture.cancelled.set(true);
                return null;
            }).when(fixture.context).convertVanillaDataToCeleritasData(any(ChunkBuildBuffers.class));
            assertNull(fixture.execute());
            assertFalse(fixture.task.captureDeferred());
            fixture.assertOriginalBuildRetainedSnapshot();
        }
    }

    @Test
    void aRealDeferredModelStillTransfersItsSnapshotAndScratch() {
        try (var fixture = new Fixture(Blocks.STONE.getDefaultState())) {
            assertNull(fixture.execute());
            assertTrue(fixture.task.captureDeferred());
            verify(fixture.context).swapWorldSlice(any(WorldSlice.class));
            fixture.task.publishTerrainHandoff();
            assertEquals(1, fixture.scheduler.pendingCount());
            assertEquals(1, fixture.captures.size());
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final ArrayDeque<Runnable> captures = new ArrayDeque<>();
        private final ChunkBuilder builder = new ChunkBuilder(ChunkBuilder.ManagedBlocker.NONE,
                () -> new ChunkBuildContext(null), -1);
        private final WorldSlice slice = mock(WorldSlice.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        private final WorldSlice spareSlice = mock(WorldSlice.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        private final DeferredMeshScheduler scheduler = new DeferredMeshScheduler(null, builder,
                () -> spareSlice, captures::add, captures::remove, new ArrayDeque<>());
        private final ChunkBuildBuffers scratch = scheduler.acquireBuffers();
        private final VintageChunkBuildContext context = mock(VintageChunkBuildContext.class,
                withSettings().mockMaker(MockMakers.SUBCLASS));
        private final Minecraft client = mock(Minecraft.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final CancellationToken token = new CancellationToken() {
            @Override public boolean isCancelled() { return cancelled.get(); }
            @Override public void setCancelled() { cancelled.set(true); }
        };
        private final List<String> previousConfigured = ActiniumRuntime.options().performance.deferredBlockIds;
        private final ChunkBuilderMeshingTask task;

        private Fixture(IBlockState markedState) {
            ActiniumRuntime.options().performance.deferredBlockIds = List.of();
            scheduler.releaseBuffers(scratch);
            when(context.getDeferredMask()).thenReturn(new long[64]);
            when(context.getWorldSlice()).thenReturn(slice);
            when(context.swapWorldSlice(spareSlice)).thenReturn(slice);
            when(context.getBlockRenderer()).thenReturn(mock(VintageBlockRenderer.class,
                    withSettings().mockMaker(MockMakers.SUBCLASS)));
            when(slice.getBlockState(any(BlockPos.class))).thenAnswer(call -> {
                BlockPos pos = call.getArgument(0);
                return pos.equals(BlockPos.ORIGIN) ? markedState : Blocks.AIR.getDefaultState();
            });
            when(slice.confirmedBaseAir()).thenReturn(bit -> markedState == Blocks.AIR.getDefaultState() || bit != 0);

            RenderSection section = new RenderSection(null, 0, 0, 0);
            section.attachTerrain(new TerrainSection());
            task = new ChunkBuilderMeshingTask(section, mock(ChunkRenderContext.class), 1,
                    new Vector3d(), false, context);
            task.bindScheduler(scheduler, false, () -> { });
            TerrainWork conservativeMask = new TerrainWork() {
                @Override
                public boolean deferBlocks(long[] mask, boolean deferred) {
                    mask[0] |= 1L;
                    return true;
                }
            };
            task.attachTerrainTask(new TerrainTask(new TerrainPipeline() {}, conservativeMask,
                    section, ChunkUpdateType.REBUILD, false, 1, new ArrayDeque<>()));
        }

        private ChunkBuildOutput execute() {
            try (var minecraft = mockStatic(Minecraft.class)) {
                minecraft.when(Minecraft::getMinecraft).thenReturn(client);
                return task.execute(context, token);
            }
        }

        private void assertOriginalBuildRetainedSnapshot() {
            verify(context, never()).swapWorldSlice(any(WorldSlice.class));
            assertEquals(0, scheduler.pendingCount());
            assertTrue(captures.isEmpty());
            ChunkBuildBuffers returned = scheduler.acquireBuffers();
            try {
                assertSame(scratch, returned);
            } finally {
                scheduler.releaseBuffers(returned);
            }
        }

        @Override
        public void close() {
            try {
                builder.shutdown();
            } finally {
                try {
                    scheduler.releaseOrphans();
                } finally {
                    ActiniumRuntime.options().performance.deferredBlockIds = previousConfigured;
                }
            }
        }
    }
}

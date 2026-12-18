package com.dhj.actinium.render.tesr;

import com.gtnewhorizons.angelica.rendering.tesr.ProjectedShadowWriter;
import com.gtnewhorizons.angelica.rendering.tesr.ShadowInstanceWriter;
import com.gtnewhorizons.angelica.rendering.tesr.TesrLightCache;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.GameType;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EntityShadowProjectionTest {
    @BeforeAll
    static void bootstrap() { Bootstrap.register(); }

    @BeforeEach
    void clearSamples() { TesrLightCache.clear(); }

    @Test
    void restoresEntityAndItemWhenUpdatingShadowUniformsFails() {
        var settings = BlockRenderingSettings.INSTANCE;
        var previous = settings.getEntityIds();
        var state = CapturedRenderingState.INSTANCE;
        state.pushCurrentEntityAndItem();
        try {
            settings.setEntityIds(Object2IntMaps.singleton(new NamespacedId("minecraft:entity_shadow"), 42));
            state.setCurrentEntityAndItem(7, 19);
            var changes = new ArrayList<List<Integer>>();
            state.setEntityIdsListener(() -> {
                changes.add(List.of(state.getCurrentRenderedEntity(), state.getCurrentRenderedItem()));
                if (state.getCurrentRenderedEntity() == 42) throw new IllegalStateException("uniform update failed");
            });
            changes.clear();
            var renderer = new EntityShadowRendererImpl();
            assertThrows(IllegalStateException.class, () -> renderer.drawTagged(null, 1, null, 0, 0, 0, 1, 0));
            assertEquals(List.of(List.of(42, 0), List.of(7, 19)), changes);
            assertEquals(7, state.getCurrentRenderedEntity());
            assertEquals(19, state.getCurrentRenderedItem());
        } finally {
            state.setEntityIdsListener(null);
            settings.setEntityIds(previous);
            state.popCurrentEntityAndItem();
        }
    }

    @Test
    void reproducesVanillaReceiverSelectionProjectionAndOrder() {
        final ProjectionWorld world = new ProjectionWorld();
        final EntityShadowRendererImpl renderer = new EntityShadowRendererImpl();
        for (float size : new float[]{0.5F, 1.3F, 2.1F}) {
            for (float alpha : new float[]{0.0F, 0.7F, 3.0F}) {
                final double ex = -17.25D;
                final double ey = 65.2D;
                final double ez = 21.75D;
                final double x = 2.125D;
                final double y = -3.25D;
                final double z = -7.875D;
                final RecordingWriter instances = new RecordingWriter();
                renderer.sample(world, instances, null, x, y, z, alpha, size, ex, ey, ez);
                final List<float[]> expected = vanillaVertices(world, x, y, z, alpha, size, ex, ey, ez);
                assertEquals(expected.size(), instances.vertices.size());
                for (int i = 0; i < expected.size(); i++) {
                    final float[] original = expected.get(i);
                    final float[] actual = instances.vertices.get(i);
                    for (int component = 0; component < original.length; component++) {
                        assertEquals(original[component], actual[component], 0.000001F,
                            "vertex " + i + " component " + component);
                    }
                }
            }
        }
        assertFalse(world.receiverBoundsPositions.isEmpty());
        for (BlockPos position : world.receiverBoundsPositions) assertEquals(65, position.getY());
    }

    @Test
    void skipsReceiversAboveTheEntityAndDoesNotShiftTheSamplingHeight() {
        final ProjectionWorld world = new ProjectionWorld();
        final RecordingWriter instances = new RecordingWriter();
        new EntityShadowRendererImpl().sample(world, instances, null,
            0.0D, 0.0D, 0.0D, 1.0F, 0.5F, -17.25D, 64.9D, 21.75D);
        assertEquals(0, instances.size());
        assertEquals(0, world.receiverBoundsPositions.size());
    }

    @Test
    void sampledReceiverInputsReproduceVanillaWithoutCpuProjection() {
        final ProjectionWorld world = new ProjectionWorld();
        final RawWriter writer = new RawWriter();
        final double ex = -17.25D, ey = 65.2D, ez = 21.75D;
        final double x = 2.125D, y = -3.25D, z = -7.875D;
        new EntityShadowRendererImpl().sample(world, writer, null, x, y, z, 0.7F, 1.3F, ex, ey, ez);
        final List<float[]> expected = vanillaVertices(world, x, y, z, 0.7F, 1.3F, ex, ey, ez);
        assertEquals(1, writer.entities);
        assertEquals(expected.size(), writer.vertices.size());
        for (int i = 0; i < expected.size(); i++) {
            for (int component = 0; component < expected.get(i).length; component++) {
                assertEquals(expected.get(i)[component], writer.vertices.get(i)[component], 0.000002F,
                    "sampled receiver " + i + " component " + component);
            }
        }
    }

    private static final class RawWriter implements ProjectedShadowWriter {
        private final float[] projection = new float[8];
        private final List<float[]> vertices = new ArrayList<>();
        private int entities;
        private int receivers;

        @Override
        public boolean projectsReceivers() { return true; }

        @Override
        public int size() { return receivers; }

        @Override
        public void projection(float x, float y, float z, float fx, float fy, float fz, float size, float alpha) {
            projection[0] = x;
            projection[1] = y;
            projection[2] = z;
            projection[3] = fx;
            projection[4] = fy;
            projection[5] = fz;
            projection[6] = size;
            projection[7] = alpha;
            entities++;
        }

        @Override
        public void receiver(float minX, float minY, float minZ, float maxX, float maxZ,
                             float blockY, float brightness) {
            receivers++;
            final float alpha = (projection[7] - (projection[4] - blockY) * 0.5F) * 0.5F * brightness;
            if (alpha < 0F) return;
            final int packedAlpha = (int) (Math.min(1F, alpha) * 255F);
            for (int corner = 0; corner < 4; corner++) {
                final float rx = corner < 2 ? minX : maxX;
                final float rz = corner == 0 || corner == 3 ? minZ : maxZ;
                vertices.add(new float[]{
                    projection[0] + rx - projection[3],
                    projection[1] + minY - projection[4] + 0.015625F,
                    projection[2] + rz - projection[5],
                    (projection[3] - rx) * 0.5F / projection[6] + 0.5F,
                    (projection[5] - rz) * 0.5F / projection[6] + 0.5F,
                    packedAlpha
                });
            }
        }

        @Override
        public void quad(float minX, float y, float minZ, float maxX, float maxZ,
                         float u0, float v0, float u1, float v1, int colorABGR) {
            throw new AssertionError("projected receiver sampling must bypass CPU quad construction");
        }
    }

    private static List<float[]> vanillaVertices(ProjectionWorld world, double x, double y, double z,
                                                 float alpha, float size, double ex, double ey, double ez) {
        final List<float[]> vertices = new ArrayList<>();
        final double ox = x - ex;
        final double oy = y - ey;
        final double oz = z - ez;
        final BlockPos min = new BlockPos(MathHelper.floor(ex - size), MathHelper.floor(ey - size), MathHelper.floor(ez - size));
        final BlockPos max = new BlockPos(MathHelper.floor(ex + size), MathHelper.floor(ey), MathHelper.floor(ez + size));
        for (BlockPos pos : BlockPos.getAllInBoxMutable(min, max)) {
            final IBlockState state = world.getBlockState(pos.down());
            if (state.getRenderType() == EnumBlockRenderType.INVISIBLE
                || world.getLightFromNeighbors(pos) <= 3 || !state.isFullCube()) continue;
            double opacity = (alpha - (y - (pos.getY() + oy)) / 2.0D) * 0.5D
                * world.provider.getLightBrightnessTable()[world.getLightFromNeighbors(pos)];
            if (opacity < 0.0D) continue;
            if (opacity > 1.0D) opacity = 1.0D;
            final AxisAlignedBB bounds = state.getBoundingBox(world, pos);
            final double x0 = pos.getX() + bounds.minX + ox;
            final double x1 = pos.getX() + bounds.maxX + ox;
            final double py = pos.getY() + bounds.minY + oy + 0.015625D;
            final double z0 = pos.getZ() + bounds.minZ + oz;
            final double z1 = pos.getZ() + bounds.maxZ + oz;
            final float u0 = (float) ((x - x0) / 2.0D / size + 0.5D);
            final float u1 = (float) ((x - x1) / 2.0D / size + 0.5D);
            final float v0 = (float) ((z - z0) / 2.0D / size + 0.5D);
            final float v1 = (float) ((z - z1) / 2.0D / size + 0.5D);
            final int packedAlpha = (int) ((float) opacity * 255F);
            vertices.add(new float[]{(float) x0, (float) py, (float) z0, u0, v0, packedAlpha});
            vertices.add(new float[]{(float) x0, (float) py, (float) z1, u0, v1, packedAlpha});
            vertices.add(new float[]{(float) x1, (float) py, (float) z1, u1, v1, packedAlpha});
            vertices.add(new float[]{(float) x1, (float) py, (float) z0, u1, v0, packedAlpha});
        }
        return vertices;
    }

    private static final class RecordingWriter implements ShadowInstanceWriter {
        private final List<float[]> vertices = new ArrayList<>();

        @Override
        public int size() { return vertices.size() / 4; }

        @Override
        public void quad(float x0, float y, float z0, float x1, float z1,
                         float u0, float v0, float u1, float v1, int color) {
            final int alpha = color >>> 24;
            vertices.add(new float[]{x0, y, z0, u0, v0, alpha});
            vertices.add(new float[]{x0, y, z1, u0, v1, alpha});
            vertices.add(new float[]{x1, y, z1, u1, v1, alpha});
            vertices.add(new float[]{x1, y, z0, u1, v0, alpha});
        }
    }

    private static final class ProjectionWorld extends World {
        private final List<BlockPos> receiverBoundsPositions = new ArrayList<>();
        private final Block receiver = new Block(Material.ROCK) {
            @Override
            public boolean isFullCube(IBlockState state) { return true; }

            @Override
            public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess access, BlockPos pos) {
                receiverBoundsPositions.add(pos.toImmutable());
                return new AxisAlignedBB(0.125D, 0.25D, 0.0625D, 0.875D, 0.75D, 0.9375D);
            }
        };

        ProjectionWorld() {
            super(new SaveHandlerMP(), new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL,
                false, false, WorldType.DEFAULT), "ShadowProjection"), new WorldProviderSurface(), new Profiler(), true);
            final float[] table = provider.getLightBrightnessTable();
            for (int i = 0; i < table.length; i++) table[i] = (i + 1F) / table.length;
        }

        @Override
        public IBlockState getBlockState(BlockPos pos) {
            return pos.getY() == 64 && Math.floorMod(pos.getX() + pos.getZ(), 4) != 0
                ? receiver.getDefaultState() : Blocks.AIR.getDefaultState();
        }

        @Override
        public int getLightFromNeighbors(BlockPos pos) {
            return Math.floorMod(pos.getX() * 3 + pos.getZ() * 7, 16);
        }

        @Override
        protected IChunkProvider createChunkProvider() { return null; }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
    }
}

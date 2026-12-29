package net.coderbot.iris.uniforms;

import com.gtnewhorizon.gtnhlib.client.renderer.postprocessing.PostProcessingBridge;
import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiBossOverlay;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.monster.EntityBlaze;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.MobEffects;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.potion.PotionEffect;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.DimensionType;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.joml.Vector2i;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class ViewUniformsTest {
    @BeforeAll
    static void bootstrap() {
        Launch.blackboard = new HashMap<>();
        Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
        Bootstrap.register();
    }

    @Test
    void spectatingUsesTheMobEffectsAndTheLocalPlayersSyncedFireFlag() {
        var game = game();
        var mob = mock(EntityBlaze.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(game.getRenderViewEntity()).thenReturn(mob);
        when(game.player.isBurning()).thenReturn(true, false);
        when(mob.getActivePotionEffect(MobEffects.BLINDNESS)).thenReturn(new PotionEffect(MobEffects.BLINDNESS, 8));
        when(mob.getActivePotionEffect(MobEffects.NIGHT_VISION)).thenReturn(new PotionEffect(MobEffects.NIGHT_VISION, 100));
        var uniforms = uniforms(game, new FrameUpdateNotifier());
        var state = CapturedRenderingState.INSTANCE;
        float previous = state.getTickDelta();
        try {
            state.setTickDelta(0.375F);
            PostProcessingBridge.setNightVisionBrightnessInvoker((entity, fraction) -> {
                assertSame(mob, entity);
                assertEquals(0.375F, fraction.floatValue());
                return 0.725F;
            });
            assertEquals(0.4F, read(uniforms, "blindness").floatReturn);
            assertEquals(0.725F, read(uniforms, "nightVision").floatReturn);
            assertTrue(read(uniforms, "is_burning").booleanReturn);

            when(game.getRenderViewEntity()).thenReturn(mock(Entity.class, withSettings().mockMaker(MockMakers.SUBCLASS)));
            assertEquals(0, read(uniforms, "blindness").floatReturn);
            assertEquals(0, read(uniforms, "nightVision").floatReturn);
            assertFalse(read(uniforms, "is_burning").booleanReturn);
            game.player = null;
            assertFalse(read(uniforms, "is_burning").booleanReturn);
        } finally {
            PostProcessingBridge.setNightVisionBrightnessInvoker(null);
            state.setTickDelta(previous);
        }
    }

    @Test
    void spectatingAnEmissiveMobSamplesTheSlabAtItsEyesInsteadOfTheBrightNextChunk() {
        var game = game();
        game.world = world(DimensionType.OVERWORLD);
        var chunks = game.world.getChunkProvider();
        var slab = new ExtendedBlockStorage(64, true);
        chunks.loadChunk(-1, 0).getBlockStorageArray()[4] = slab;
        slab.set(15, 0, 8, Blocks.STONE_SLAB.getDefaultState());
        slab.setBlockLight(15, 0, 8, 3);
        slab.setSkyLight(15, 0, 8, 9);
        var adjacent = new ExtendedBlockStorage(64, true);
        chunks.loadChunk(0, 0).getBlockStorageArray()[4] = adjacent;
        adjacent.setBlockLight(0, 0, 8, 14);
        adjacent.setSkyLight(0, 0, 8, 15);
        var mob = mock(EntityBlaze.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        mob.world = game.world;
        mob.posX = -0.25;
        mob.posY = 62.75;
        mob.posZ = 8.25;
        when(mob.getEyeHeight()).thenReturn(1.5F);
        when(mob.getBrightnessForRender()).thenCallRealMethod();
        when(game.getRenderViewEntity()).thenReturn(mob);
        var updates = new FrameUpdateNotifier();
        var uniforms = uniforms(game, updates);
        updates.onNewFrame();
        assertEquals(new Vector2i(48, 144), read(uniforms, "eyeBrightness").objectReturn);
        assertEquals(new Vector2i(48, 144), read(uniforms, "eyeBrightnessSmooth").objectReturn);
        chunks.unloadChunk(-1, 0);
        assertEquals(new Vector2i(0, 240), read(uniforms, "eyeBrightness").objectReturn);
        game.world = null;
        assertEquals(new Vector2i(), read(uniforms, "eyeBrightness").objectReturn);
    }

    @Test
    void playerEyeLightClampsBelowBedrockAndSkipsColumnsOutsideTheWorld() {
        var game = game();
        var world = new LightWorld();
        world.sky = 11;
        world.block = 5;
        game.player.world = game.world = world;
        game.player.posX = -30_000_000;
        game.player.posY = -4.5;
        game.player.posZ = 29_999_999.5;
        when(game.player.getEyeHeight()).thenReturn(1.625F);
        when(game.getRenderViewEntity()).thenReturn(game.player);
        var uniforms = uniforms(game, new FrameUpdateNotifier());
        assertEquals(new Vector2i(80, 176), read(uniforms, "eyeBrightness").objectReturn);
        assertEquals(new BlockPos(-30_000_000, 0, 29_999_999), world.lastSample);
        assertEquals(1, world.lookups);

        game.player.posY = 254.375;
        assertEquals(new Vector2i(0, 240), read(uniforms, "eyeBrightness").objectReturn);
        game.player.posY = 64;
        game.player.posX = -30_000_000.25;
        assertEquals(new Vector2i(0, 240), read(uniforms, "eyeBrightness").objectReturn);
        game.player.posX = 0;
        game.player.posZ = 30_000_000;
        assertEquals(new Vector2i(0, 240), read(uniforms, "eyeBrightness").objectReturn);
        assertEquals(1, world.lookups);

        game.player.posZ = 0;
        world.loaded = false;
        assertEquals(new Vector2i(0, 240), read(uniforms, "eyeBrightness").objectReturn);
        assertEquals(2, world.lookups);
    }

    @Test
    void netherEyeLightHasNoSkyComponentEvenAfterTheColumnUnloads() {
        var game = game();
        game.player.world = game.world = world(DimensionType.NETHER);
        var chunks = game.world.getChunkProvider();
        var dark = new ExtendedBlockStorage(64, false);
        chunks.loadChunk(0, 0).getBlockStorageArray()[4] = dark;
        dark.setBlockLight(0, 1, 0, 6);
        game.player.posY = 64;
        when(game.player.getEyeHeight()).thenReturn(1.625F);
        when(game.getRenderViewEntity()).thenReturn(game.player);
        var uniforms = uniforms(game, new FrameUpdateNotifier());
        assertEquals(new Vector2i(96, 0), read(uniforms, "eyeBrightness").objectReturn);
        chunks.unloadChunk(0, 0);
        assertEquals(new Vector2i(), read(uniforms, "eyeBrightness").objectReturn);
    }

    @Test
    void darknessResetsTheCaveSoundCycleButKeepsConstantMood() {
        var game = game();
        game.player.world = game.world = new LightWorld();
        game.player.addedToChunk = true;
        game.player.posY = 48;
        when(game.getRenderViewEntity()).thenReturn(game.player);
        var uniforms = uniforms(game, new FrameUpdateNotifier());
        try {
            advance(game.player, 3000);
            assertEquals(0.5F, read(uniforms, "playerMood").floatReturn, 0.0001F);
            assertEquals(0.5F, read(uniforms, "constantMood").floatReturn, 0.0001F);
            advance(game.player, 3001);
            assertEquals(0.0F, read(uniforms, "playerMood").floatReturn, 0.0002F);
            assertEquals(1.0F, read(uniforms, "constantMood").floatReturn);
        } finally {
            PlayerMood.LOCAL.tick(null);
        }
    }

    @Test
    void moodUsesLocalLightOncePerPlayerTickEvenWhenSpectating() {
        var game = game();
        var world = new LightWorld();
        game.player.world = game.world = world;
        game.player.addedToChunk = true;
        game.player.posX = -0.25;
        game.player.posY = 48;
        game.player.posZ = -16.25;
        when(game.getRenderViewEntity()).thenReturn(game.player);
        var uniforms = uniforms(game, new FrameUpdateNotifier());
        try {
            advance(game.player, 60);
            float dark = read(uniforms, "playerMood").floatReturn;
            var mob = mock(EntityBlaze.class, withSettings().mockMaker(MockMakers.SUBCLASS));
            when(game.getRenderViewEntity()).thenReturn(mob);
            world.sky = world.block = 15;
            advance(game.player, 1);
            assertEquals(0.0F, read(uniforms, "playerMood").floatReturn);
            assertEquals(0.0F, read(uniforms, "constantMood").floatReturn);
            when(game.getRenderViewEntity()).thenReturn(game.player);
            PlayerMood.LOCAL.tick(game.player);
            assertEquals(dark - 0.001F, read(uniforms, "playerMood").floatReturn);
            world.sky = 0;
            world.block = 1;
            advance(game.player, 1);
            assertEquals(dark - 0.001F, read(uniforms, "constantMood").floatReturn);
            world.loaded = false;
            advance(game.player, 1);
            assertEquals(dark - 0.002F, read(uniforms, "constantMood").floatReturn, 0.000001F);
            assertEquals(game.player.ticksExisted, world.lookups);
            game.world = null;
            assertEquals(0.0F, read(uniforms, "playerMood").floatReturn);
        } finally {
            PlayerMood.LOCAL.tick(null);
        }
    }

    @Test
    void aWorldChangeOrRespawnClearsMoodBeforeTheNextTick() {
        var game = game();
        game.player.world = game.world = new LightWorld();
        game.player.addedToChunk = true;
        when(game.getRenderViewEntity()).thenAnswer(call -> game.player);
        var uniforms = uniforms(game, new FrameUpdateNotifier());
        try {
            advance(game.player, 3);
            float previous = read(uniforms, "constantMood").floatReturn;
            game.world = new LightWorld();
            assertEquals(0.0F, read(uniforms, "constantMood").floatReturn);
            game.player.world = game.world;
            advance(game.player, 1);
            float fresh = read(uniforms, "constantMood").floatReturn;
            assertTrue(fresh > 0 && fresh < previous);
            game.player = mock(EntityPlayerSP.class, withSettings().mockMaker(MockMakers.SUBCLASS));
            game.player.world = game.world;
            game.player.addedToChunk = true;
            assertEquals(0.0F, read(uniforms, "playerMood").floatReturn);
            advance(game.player, 1);
            assertEquals(fresh, read(uniforms, "playerMood").floatReturn);
        } finally {
            PlayerMood.LOCAL.tick(null);
        }
    }

    private static void advance(EntityPlayerSP player, int ticks) {
        for (int i = 0; i < ticks; i++) {
            player.ticksExisted++;
            PlayerMood.LOCAL.tick(player);
        }
    }

    @Test
    void bossOverlayControlsFogOnlyWhileTheWorldIsLoaded() {
        var game = game();
        var overlay = mock(GuiBossOverlay.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        game.ingameGUI = mock(GuiIngame.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(game.ingameGUI.getBossOverlay()).thenReturn(overlay);
        when(overlay.shouldCreateFog()).thenReturn(false, true, false, true);
        assertFalse(IrisExclusiveUniforms.isHeavyFog(game));
        assertTrue(IrisExclusiveUniforms.isHeavyFog(game));
        assertFalse(IrisExclusiveUniforms.isHeavyFog(game));
        game.world = null;
        assertFalse(IrisExclusiveUniforms.isHeavyFog(game));
    }

    private static Minecraft game() {
        var game = mock(Minecraft.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        game.player = mock(EntityPlayerSP.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        game.world = mock(WorldClient.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        return game;
    }

    private static WorldClient world(DimensionType dimension) {
        return new WorldClient(null, new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
            dimension.getId(), EnumDifficulty.NORMAL, new Profiler());
    }

    private static CustomUniformFixedInputUniformsHolder uniforms(Minecraft game, FrameUpdateNotifier updates) {
        var builder = new CustomUniformFixedInputUniformsHolder.Builder();
        CommonUniforms.addViewUniforms(builder, game, updates, 1.0F);
        return builder.build();
    }

    private static FunctionReturn read(CustomUniformFixedInputUniformsHolder uniforms, String name) {
        var value = uniforms.getUniform(name);
        value.update();
        var result = new FunctionReturn();
        value.writeTo(result);
        return result;
    }

    private static final class LightWorld extends WorldClient {
        int sky;
        int block;
        int lookups;
        boolean loaded = true;
        BlockPos lastSample;

        LightWorld() {
            super(null, new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                DimensionType.OVERWORLD.getId(), EnumDifficulty.NORMAL, new Profiler());
        }

        @Override
        protected IChunkProvider createChunkProvider() {
            return new ChunkProviderClient(this) {
                final Chunk chunk = new Chunk(LightWorld.this, 0, 0) {
                    @Override
                    public int getLightFor(EnumSkyBlock layer, BlockPos pos) {
                        lastSample = pos.toImmutable();
                        return layer == EnumSkyBlock.SKY ? sky : block;
                    }
                };

                @Override
                public Chunk getLoadedChunk(int x, int z) {
                    lookups++;
                    return loaded ? chunk : null;
                }

                @Override
                public Chunk provideChunk(int x, int z) {
                    throw new AssertionError("Light sampling must only read loaded chunks");
                }
            };
        }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            throw new AssertionError("The client chunk check may supply an empty column");
        }
    }
}

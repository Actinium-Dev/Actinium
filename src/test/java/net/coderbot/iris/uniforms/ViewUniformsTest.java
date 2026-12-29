package net.coderbot.iris.uniforms;

import com.gtnewhorizon.gtnhlib.client.renderer.postprocessing.PostProcessingBridge;
import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiBossOverlay;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.monster.EntityBlaze;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.MobEffects;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.math.BlockPos;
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
    void emissiveMobKeepsItsEyesAmbientBlockAndSkyLightInBothUniforms() {
        var game = game();
        var mob = mock(EntityBlaze.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        mob.posX = -1.25;
        mob.posY = 62.75;
        mob.posZ = 28.0;
        when(mob.getEyeHeight()).thenReturn(1.5F);
        when(mob.getBrightnessForRender()).thenCallRealMethod();
        when(game.getRenderViewEntity()).thenReturn(mob);
        when(game.world.getCombinedLight(new BlockPos(-2, 64, 28), 0)).thenReturn(9 << 20 | 3 << 4);
        var updates = new FrameUpdateNotifier();
        var uniforms = uniforms(game, updates);
        updates.onNewFrame();
        assertEquals(new Vector2i(48, 144), read(uniforms, "eyeBrightness").objectReturn);
        assertEquals(new Vector2i(48, 144), read(uniforms, "eyeBrightnessSmooth").objectReturn);
        game.world = null;
        assertEquals(new Vector2i(), read(uniforms, "eyeBrightness").objectReturn);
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
}

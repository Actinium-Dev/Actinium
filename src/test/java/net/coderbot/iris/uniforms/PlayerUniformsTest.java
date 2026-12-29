package net.coderbot.iris.uniforms;

import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.util.EnumHandSide;
import net.minecraft.util.math.Vec3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class PlayerUniformsTest {
    @BeforeAll
    static void bootstrap() {
        Launch.blackboard = new HashMap<>();
        Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
        Bootstrap.register();
    }

    @Test
    void remainingAirReachesZeroAndHandednessTracksSettingsChanges() {
        var client = survivalClient();
        when(client.player.getAir()).thenReturn(150, 0);
        var builder = new CustomUniformFixedInputUniformsHolder.Builder();
        IrisExclusiveUniforms.addPlayerUniforms(builder, client);
        var uniforms = builder.build();

        client.gameSettings.mainHand = EnumHandSide.LEFT;
        assertFalse(read(uniforms, "isRightHanded").booleanReturn);
        assertEquals(0.5f, read(uniforms, "currentPlayerAir").floatReturn);
        client.gameSettings.mainHand = EnumHandSide.RIGHT;
        assertTrue(read(uniforms, "isRightHanded").booleanReturn);
        assertEquals(0.0f, read(uniforms, "currentPlayerAir").floatReturn);

        when(client.playerController.gameIsSurvivalOrAdventure()).thenReturn(false);
        assertEquals(-1.0f, read(uniforms, "currentPlayerAir").floatReturn);
        assertEquals(-1.0f, read(uniforms, "maxPlayerAir").floatReturn);
    }

    @Test
    void packExpressionTracksArmorAndFlightAcrossPlayerChanges() {
        var client = survivalClient();
        var builder = new CustomUniforms.Builder();
        builder.addVariable("bool", "protectedFlight", "isElytraFlying && currentPlayerArmor * maxPlayerArmor > 10.0", true);
        var uniforms = builder.build(holder -> IrisExclusiveUniforms.addPlayerUniforms(holder, client));
        when(client.player.isElytraFlying()).thenReturn(true);
        when(client.player.getTotalArmorValue()).thenReturn(12);
        var result = new FunctionReturn();
        uniforms.update();
        uniforms.getVariable("protectedFlight").evaluateTo(uniforms, result);
        assertTrue(result.booleanReturn);
        uniforms.getVariable("currentPlayerArmor").evaluateTo(uniforms, result);
        assertEquals(0.24f, result.floatReturn);

        when(client.playerController.gameIsSurvivalOrAdventure()).thenReturn(false);
        uniforms.update();
        uniforms.getVariable("currentPlayerArmor").evaluateTo(uniforms, result);
        assertEquals(-1.0f, result.floatReturn);
        client.player = null;
        uniforms.update();
        uniforms.getVariable("isElytraFlying").evaluateTo(uniforms, result);
        assertFalse(result.booleanReturn);
    }

    @Test
    void cameraEntitySuppliesIndependentLookAndBodyDirections() {
        var client = survivalClient();
        var camera = mock(EntityLivingBase.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(client.getRenderViewEntity()).thenReturn(camera);
        when(camera.getLook(0.25f)).thenReturn(new Vec3d(1, 0, 0));
        when(camera.getForward()).thenReturn(new Vec3d(0, 0, -1));
        var builder = new CustomUniformFixedInputUniformsHolder.Builder();
        IrisExclusiveUniforms.addPlayerUniforms(builder, client);
        var uniforms = builder.build();
        float previousDelta = CapturedRenderingState.INSTANCE.getTickDelta();
        try {
            CapturedRenderingState.INSTANCE.setTickDelta(0.25f);
            assertEquals(new Vector3f(1, 0, 0), read(uniforms, "playerLookVector").objectReturn);
            assertEquals(new Vector3f(0, 0, -1), read(uniforms, "playerBodyVector").objectReturn);
            when(client.getRenderViewEntity()).thenReturn(null);
            assertEquals(new Vector3f(), read(uniforms, "playerLookVector").objectReturn);
            assertEquals(new Vector3f(), read(uniforms, "playerBodyVector").objectReturn);
        } finally {
            CapturedRenderingState.INSTANCE.setTickDelta(previousDelta);
        }
    }

    private static Minecraft survivalClient() {
        var client = mock(Minecraft.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.player = mock(EntityPlayerSP.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.playerController = mock(PlayerControllerMP.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.gameSettings = mock(GameSettings.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(client.playerController.gameIsSurvivalOrAdventure()).thenReturn(true);
        return client;
    }

    private static FunctionReturn read(CustomUniformFixedInputUniformsHolder uniforms, String name) {
        var uniform = uniforms.getUniform(name);
        uniform.update();
        var result = new FunctionReturn();
        uniform.writeTo(result);
        return result;
    }
}

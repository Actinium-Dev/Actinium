package net.coderbot.iris.uniforms;

import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.util.EnumHandSide;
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
        var client = mock(Minecraft.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.player = mock(EntityPlayerSP.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.playerController = mock(PlayerControllerMP.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.gameSettings = mock(GameSettings.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(client.playerController.gameIsSurvivalOrAdventure()).thenReturn(true);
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

    private static FunctionReturn read(CustomUniformFixedInputUniformsHolder uniforms, String name) {
        var uniform = uniforms.getUniform(name);
        uniform.update();
        var result = new FunctionReturn();
        uniform.writeTo(result);
        return result;
    }
}

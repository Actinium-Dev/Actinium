package net.coderbot.iris.uniforms;

import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.world.WorldProviderEnd;
import net.minecraft.world.WorldProviderHell;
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

class WorldInfoUniformsTest {
    @BeforeAll
    static void bootstrap() {
        Launch.blackboard = new HashMap<>();
        Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
        Bootstrap.register();
    }

    @Test
    void dimensionsWithoutSkylightCanHaveDifferentCeilings() {
        var nether = new WorldProviderHell();
        nether.init();
        var end = new WorldProviderEnd();
        assertEquals(end.hasSkyLight(), nether.hasSkyLight());
        assertFalse(IrisExclusiveUniforms.WorldInfoUniforms.hasCeiling(end));
        assertTrue(IrisExclusiveUniforms.WorldInfoUniforms.hasCeiling(nether));
    }

    @Test
    void seaLevelAndLogicalHeightFollowTheActiveWorld() {
        var client = mock(Minecraft.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.world = world(63, 256);
        var builder = new CustomUniforms.Builder();
        builder.addVariable("int", "usableHeight", "logicalHeightLimit - seaLevel", true);
        var uniforms = builder.build(holder -> IrisExclusiveUniforms.WorldInfoUniforms.addWorldInfoUniforms(holder, client));
        var result = new FunctionReturn();
        uniforms.update();
        uniforms.getVariable("usableHeight").evaluateTo(uniforms, result);
        assertEquals(193, result.intReturn);

        client.world = world(32, 128);
        uniforms.update();
        uniforms.getVariable("usableHeight").evaluateTo(uniforms, result);
        assertEquals(96, result.intReturn);

        client.world = null;
        uniforms.update();
        uniforms.getVariable("usableHeight").evaluateTo(uniforms, result);
        assertEquals(256, result.intReturn);
    }

    private static WorldClient world(int seaLevel, int logicalHeight) {
        var world = mock(WorldClient.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(world.getSeaLevel()).thenReturn(seaLevel);
        when(world.getActualHeight()).thenReturn(logicalHeight);
        return world;
    }
}

package net.coderbot.iris.uniforms;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import net.irisshaders.iris.api.v0.item.IrisItemLightProvider;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.util.EnumHand;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class HeldLightUniformsTest {
    @BeforeAll
    static void bootstrap() {
        Launch.blackboard = new HashMap<>();
        Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
        Bootstrap.register();
    }

    @Test
    void setupReadsBothHandsOnceBeforeTheFirstFrame() {
        var client = mock(Minecraft.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.player = mock(EntityPlayerSP.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var lamp = new Lamp();
        when(client.player.getHeldItem(EnumHand.MAIN_HAND)).thenReturn(new ItemStack(lamp, 2));
        when(client.player.getHeldItem(EnumHand.OFF_HAND)).thenReturn(new ItemStack(lamp, 5));
        var frame = new FrameUpdateNotifier();
        var builder = new CustomUniformFixedInputUniformsHolder.Builder();
        IdMapUniforms.addHeldItemUniforms(frame, builder, new Object2IntOpenHashMap<>(), true, client);
        var inputs = builder.build();
        var result = new FunctionReturn();
        verify(client.player, times(0)).getHeldItem(EnumHand.MAIN_HAND);
        inputs.updateAll();
        inputs.getUniform("heldBlockLightValue").writeTo(result);
        assertEquals(5, result.intReturn);
        inputs.getUniform("heldBlockLightColor").writeTo(result);
        assertEquals(Lamp.BLUE, result.objectReturn);
        verify(client.player).getHeldItem(EnumHand.MAIN_HAND);
        verify(client.player).getHeldItem(EnumHand.OFF_HAND);
        when(client.player.getHeldItem(EnumHand.OFF_HAND)).thenReturn(new ItemStack(lamp, 1));
        frame.onNewFrame();
        inputs.updateAll();
        inputs.getUniform("heldBlockLightValue").writeTo(result);
        assertEquals(2, result.intReturn);
        verify(client.player, times(2)).getHeldItem(EnumHand.MAIN_HAND);
        verify(client.player, times(2)).getHeldItem(EnumHand.OFF_HAND);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void legacyBrightnessAndColorFollowTheSameStack(boolean legacy) {
        var client = mock(Minecraft.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.player = mock(EntityPlayerSP.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var lamp = new Lamp();
        when(client.player.getHeldItem(EnumHand.MAIN_HAND)).thenReturn(new ItemStack(lamp, 2));
        when(client.player.getHeldItem(EnumHand.OFF_HAND)).thenReturn(new ItemStack(lamp, 5));
        var frame = new FrameUpdateNotifier();
        var builder = new CustomUniformFixedInputUniformsHolder.Builder();
        IdMapUniforms.addHeldItemUniforms(frame, builder, new Object2IntOpenHashMap<>(), legacy, client);
        var inputs = builder.build();
        var result = new FunctionReturn();
        frame.onNewFrame();
        inputs.updateAll();
        inputs.getUniform("heldBlockLightColor").writeTo(result);
        assertEquals(legacy ? Lamp.BLUE : Lamp.RED, result.objectReturn);
        inputs.getUniform("heldBlockLightValue").writeTo(result);
        assertEquals(legacy ? 5 : 2, result.intReturn);
        inputs.getUniform("heldBlockLightColor2").writeTo(result);
        assertEquals(Lamp.BLUE, result.objectReturn);
        client.player = null;
        frame.onNewFrame();
        inputs.updateAll();
        inputs.getUniform("heldBlockLightColor").writeTo(result);
        assertEquals(new Vector3f(1), result.objectReturn);
        inputs.getUniform("heldBlockLightValue2").writeTo(result);
        assertEquals(0, result.intReturn);
    }

    private static final class Lamp extends Item implements IrisItemLightProvider {
        private static final Vector3f RED = new Vector3f(1, 0, 0);
        private static final Vector3f BLUE = new Vector3f(0, 0, 1);

        @Override public int getLightEmission(EntityPlayer player, ItemStack stack) {
            return stack.getCount();
        }

        @Override public Vector3f getLightColor(EntityPlayer player, ItemStack stack) {
            return stack.getCount() == 2 ? RED : BLUE;
        }
    }
}

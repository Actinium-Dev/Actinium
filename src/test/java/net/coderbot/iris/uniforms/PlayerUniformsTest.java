package net.coderbot.iris.uniforms;

import it.unimi.dsi.fastutil.ints.Int2IntMaps;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMaps;
import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.block_rendering.NbtConditionalIdMap;
import net.coderbot.iris.shaderpack.materialmap.PropertiesTokenizer;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHandSide;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.border.WorldBorder;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.HashMap;
import java.util.Map;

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

    @Test
    void selectedBlockPositionUsesTheCameraAndRespectsOutlineVisibility() {
        var pos = new BlockPos(20_000_000, 64, -20_000_000);
        var client = selecting(pos);
        var builder = new CustomUniformFixedInputUniformsHolder.Builder();
        IrisExclusiveUniforms.addPlayerUniforms(builder, client);
        var uniforms = builder.build();
        var camera = CameraUniforms.getUnshiftedCameraPosition();
        var previous = new Vector3d(camera);
        var state = CapturedRenderingState.INSTANCE;
        boolean visible = state.isBlockOutlineVisible();
        try {
            state.setBlockOutlineVisible(true);
            camera.set(20_000_000.25, 66.0, -20_000_000.75);
            assertEquals(new Vector3f(0.25f, -1.5f, 1.25f), read(uniforms, "currentSelectedBlockPos").objectReturn);
            camera.add(1, 0, 0);
            assertEquals(new Vector3f(-0.75f, -1.5f, 1.25f), read(uniforms, "currentSelectedBlockPos").objectReturn);

            state.setBlockOutlineVisible(false);
            assertEquals(new Vector3f(-256f), read(uniforms, "currentSelectedBlockPos").objectReturn);
            assertEquals(0, read(uniforms, "currentSelectedBlockId").intReturn);
            state.setBlockOutlineVisible(true);
            client.objectMouseOver = new RayTraceResult(RayTraceResult.Type.MISS, Vec3d.ZERO, EnumFacing.UP, pos);
            assertEquals(new Vector3f(-256f), read(uniforms, "currentSelectedBlockPos").objectReturn);
            assertEquals(0, read(uniforms, "currentSelectedBlockId").intReturn);
        } finally {
            camera.set(previous);
            state.setBlockOutlineVisible(visible);
        }
    }

    @Test
    void selectedBlockIdUsesTerrainMaterialsAndTileEntityConditions() {
        var pos = new BlockPos(32, 64, 64);
        var client = selecting(pos);
        var border = new WorldBorder();
        when(client.world.getWorldBorder()).thenReturn(border);
        when(client.world.getBlockState(pos)).thenReturn(Blocks.FURNACE.getStateFromMeta(2));
        var furnace = new TileEntityFurnace();
        furnace.setPos(pos);
        furnace.setCustomInventoryName("Kiln");
        when(client.world.getTileEntity(pos)).thenReturn(furnace);
        var builder = new CustomUniformFixedInputUniformsHolder.Builder();
        IrisExclusiveUniforms.addPlayerUniforms(builder, client);
        var uniforms = builder.build();
        var settings = BlockRenderingSettings.INSTANCE;
        var previousMatches = settings.getBlockMetaMatches();
        var previousNbt = settings.getBlockNbtMap();
        boolean reload = settings.isReloadRequired();
        var state = CapturedRenderingState.INSTANCE;
        boolean visible = state.isBlockOutlineVisible();
        try {
            state.setBlockOutlineVisible(true);
            settings.setBlockMetaMatches(Reference2ObjectMaps.singleton(Blocks.FURNACE, Int2IntMaps.singleton(2, 41)));
            settings.setBlockNbtMap(null);
            assertEquals(41, read(uniforms, "currentSelectedBlockId").intReturn);
            var rules = new NbtConditionalIdMap<Block>();
            rules.addCondition(Blocks.FURNACE, Map.of("CustomName", new PropertiesTokenizer.NbtValue("Kiln", true)), 42);
            settings.setBlockNbtMap(rules);
            assertEquals(42, read(uniforms, "currentSelectedBlockId").intReturn);

            when(client.world.getBlockState(pos)).thenReturn(Blocks.AIR.getDefaultState());
            assertEquals(0, read(uniforms, "currentSelectedBlockId").intReturn);
            when(client.world.getBlockState(pos)).thenReturn(Blocks.STONE.getDefaultState());
            assertEquals(-1, read(uniforms, "currentSelectedBlockId").intReturn);
            border.setTransition(16);
            assertEquals(0, read(uniforms, "currentSelectedBlockId").intReturn);
        } finally {
            state.setBlockOutlineVisible(visible);
            settings.setBlockMetaMatches(previousMatches);
            settings.setBlockNbtMap(previousNbt);
            if (!reload) settings.clearReloadRequired();
        }
    }

    private static Minecraft selecting(BlockPos pos) {
        var client = survivalClient();
        client.world = mock(WorldClient.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.objectMouseOver = new RayTraceResult(new Vec3d(pos), EnumFacing.UP, pos);
        return client;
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

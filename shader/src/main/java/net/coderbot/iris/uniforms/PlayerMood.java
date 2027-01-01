package net.coderbot.iris.uniforms;

import net.coderbot.iris.gl.uniform.UniformHolder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.util.math.BlockPos.MutableBlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.ThreadLocalRandom;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_TICK;

/** Shares one ambient light sample between both Iris mood uniforms, independently of legacy cave sounds. */
public final class PlayerMood {
    public static final PlayerMood LOCAL = new PlayerMood();
    private static final int SEARCH_EXTENT = 8;
    private static final int CAVE_DELAY = 6000;

    private final MutableBlockPos sample = new MutableBlockPos();
    private EntityPlayerSP player;
    private World world;
    private int lastTick;
    private float mood;
    private float constant;

    private PlayerMood() {}

    public void tick(@Nullable EntityPlayerSP current) {
        World level = current == null ? null : current.world;
        if (current != player || level != world) {
            player = current;
            world = level;
            mood = constant = 0.0F;
        } else if (current == null || current.ticksExisted == lastTick) {
            return;
        }
        if (current == null || level == null || !current.addedToChunk) return;
        lastTick = current.ticksExisted;

        var random = ThreadLocalRandom.current();
        sample.setPos(current.posX + random.nextInt(-SEARCH_EXTENT, SEARCH_EXTENT + 1),
            Math.max(0.0, current.posY + current.getEyeHeight() + random.nextInt(-SEARCH_EXTENT, SEARCH_EXTENT + 1)),
            current.posZ + random.nextInt(-SEARCH_EXTENT, SEARCH_EXTENT + 1));
        Chunk chunk = LightSample.loadedChunk(level, sample);
        int sky = LightSample.sky(level, chunk, sample);
        float change = sky > 0 ? sky / 15.0F * 0.001F : (LightSample.block(chunk, sample) - 1) / (float) CAVE_DELAY;
        mood = Math.max(0.0F, mood - change);
        if (mood >= 1.0F) mood = 0.0F;
        constant = Math.min(1.0F, Math.max(0.0F, constant - change));
    }

    void addUniforms(UniformHolder uniforms, Minecraft client) {
        uniforms.uniform1f(PER_TICK, "playerMood", () -> isPlayerView(client) ? mood : 0.0F);
        uniforms.uniform1f(PER_TICK, "constantMood", () -> isPlayerView(client) ? constant : 0.0F);
    }

    private boolean isPlayerView(Minecraft client) {
        return world != null && world == client.world && player != null && player == client.player
            && player.world == world && client.getRenderViewEntity() == player;
    }
}

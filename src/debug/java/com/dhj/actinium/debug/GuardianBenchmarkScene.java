package com.dhj.actinium.debug;

import com.google.common.util.concurrent.ListenableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.monster.EntityGuardian;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/** Prepares an explicitly selected disposable world before the normal rendering benchmark starts. */
final class GuardianBenchmarkScene {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final long PREPARATION_TIMEOUT = TimeUnit.SECONDS.toNanos(30);

    private final int count;
    private ListenableFuture<PreparedScene> preparation;
    private PreparedScene prepared;
    private long preparationStarted;
    private long lastCheckedTick = Long.MIN_VALUE;
    private boolean ready;

    private GuardianBenchmarkScene(int count) {
        this.count = count;
    }

    static GuardianBenchmarkScene requested(String worldFolder) {
        String scene = System.getProperty("actinium.benchmark.scene", "");
        if (scene.isEmpty()) return null;
        if (!scene.equals("guardians")) throw new IllegalArgumentException("Unknown benchmark scene: " + scene);
        String selectedWorld = System.getProperty("actinium.benchmark.world", "");
        if (selectedWorld.isEmpty() || !selectedWorld.equals(worldFolder)) {
            throw new IllegalArgumentException("Guardian benchmark requires the explicitly selected world folder");
        }
        int count = Integer.parseInt(System.getProperty("actinium.benchmark.guardianCount", "128"));
        if (count <= 0) throw new IllegalArgumentException("Guardian benchmark count must be positive");
        return new GuardianBenchmarkScene(count);
    }

    boolean prepare(Minecraft client) {
        if (ready) return true;
        if (preparation == null) {
            IntegratedServer server = client.getIntegratedServer();
            if (server == null) throw new IllegalStateException("Guardian benchmark requires an integrated server");
            UUID playerId = client.player.getUniqueID();
            preparationStarted = System.nanoTime();
            preparation = server.callFromMainThread(() -> create(server, playerId));
            return false;
        }
        if (System.nanoTime() - preparationStarted > PREPARATION_TIMEOUT) {
            throw new IllegalStateException("Guardian benchmark entities did not synchronize within 30 seconds");
        }
        if (prepared == null) {
            if (!preparation.isDone()) return false;
            try {
                prepared = preparation.get();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while preparing guardian benchmark", exception);
            } catch (ExecutionException exception) {
                throw new IllegalStateException("Failed to prepare guardian benchmark", exception.getCause());
            }
        }
        long tick = client.world.getTotalWorldTime();
        if (tick == lastCheckedTick) return false;
        lastCheckedTick = tick;
        for (int id : prepared.removedIds) {
            if (client.world.getEntityByID(id) != null) return false;
        }
        for (int id : prepared.guardianIds) {
            Entity entity = client.world.getEntityByID(id);
            if (!(entity instanceof EntityGuardian guardian) || !guardian.hasNoGravity() || !guardian.isAIDisabled()) {
                return false;
            }
        }
        ready = true;
        LOGGER.info("benchmark-scene-ready scene=guardians count={} removed={} center={},{},{}",
            count, prepared.removedIds.length, prepared.centerX, prepared.centerY, prepared.centerZ);
        return true;
    }

    private PreparedScene create(IntegratedServer server, UUID playerId) {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(playerId);
        if (player == null) throw new IllegalStateException("Guardian benchmark player has not joined the server");
        WorldServer world = player.getServerWorld();
        double cameraX = player.posX;
        double cameraY = player.posY;
        double cameraZ = player.posZ;
        float yaw = player.rotationYaw;
        int centerChunkX = MathHelper.floor(cameraX) >> 4;
        int centerChunkZ = MathHelper.floor(cameraZ) >> 4;
        for (int x = centerChunkX - 4; x <= centerChunkX + 4; x++) {
            for (int z = centerChunkZ - 4; z <= centerChunkZ + 4; z++) {
                world.getChunk(x, z);
            }
        }
        ArrayList<Entity> previous = new ArrayList<>(world.loadedEntityList);
        int removedCount = 0;
        for (Entity entity : previous) {
            if (!(entity instanceof EntityPlayer)) removedCount++;
        }
        int[] removed = new int[removedCount];
        int removedIndex = 0;
        for (Entity entity : previous) {
            if (!(entity instanceof EntityPlayer)) {
                removed[removedIndex++] = entity.getEntityId();
                entity.setDead();
            }
        }

        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.setWorldTime(6000L);
        world.getWorldInfo().setRaining(false);
        world.getWorldInfo().setThundering(false);

        double angle = Math.toRadians(yaw);
        double forwardX = -Math.sin(angle);
        double forwardZ = Math.cos(angle);
        double rightX = forwardZ;
        double rightZ = -forwardX;
        double centerX = cameraX + forwardX * 14.0;
        double centerY = MathHelper.floor(cameraY) - 10.0;
        double centerZ = cameraZ + forwardZ * 14.0;
        int columns = (int) Math.ceil(Math.sqrt(count * 2.0));
        int rows = (count + columns - 1) / columns;
        int[] ids = new int[count];
        for (int i = 0; i < count; i++) {
            double across = (i % columns - (columns - 1) * 0.5) * 1.3;
            double along = (i / columns - (rows - 1) * 0.5) * 1.3;
            EntityGuardian guardian = new EntityGuardian(world);
            guardian.setLocationAndAngles(centerX + across * rightX + along * forwardX, centerY,
                centerZ + across * rightZ + along * forwardZ, yaw + 180.0f, 0.0f);
            guardian.setNoAI(true);
            guardian.setNoGravity(true);
            guardian.setSilent(true);
            guardian.enablePersistence();
            if (!world.spawnEntity(guardian)) throw new IllegalStateException("Guardian benchmark spawn was rejected at index " + i);
            ids[i] = guardian.getEntityId();
        }
        LOGGER.info("benchmark-scene-created scene=guardians count={} removed={} center={},{},{}",
            count, removed.length, centerX, centerY, centerZ);
        return new PreparedScene(ids, removed, centerX, centerY, centerZ);
    }

    private record PreparedScene(int[] guardianIds, int[] removedIds, double centerX, double centerY, double centerZ) {}
}

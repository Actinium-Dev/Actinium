package com.dhj.actinium.client.world;

import com.dhj.actinium.mixinterface.client.world.ClientWorldEntityQueries;
import com.google.common.base.Predicate;
import com.mojang.authlib.GameProfile;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Team;
import net.minecraft.util.EntitySelectors;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.EmptyChunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientEntityQueriesTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void matchesTheOriginalWorldQueryWithoutWalkingNearbyMobs() {
        final OracleWorld world = new OracleWorld(true);
        final Mob source = world.mob(0.0D, 40.0D, 0.0D);
        final List<Mob> nearby = new ArrayList<>();
        for (int i = 0; i < 80; i++) nearby.add(world.mob((i % 8) * 0.1D, 40.0D, (i / 8) * 0.1D));
        final Player local = world.player("local", true, 0.25D, 40.0D, 0.25D);
        world.player("remote", false, 0.5D, 40.0D, 0.5D);
        world.player("far", true, 12.0D, 40.0D, 12.0D);
        final AxisAlignedBB bounds = source.getEntityBoundingBox().grow(1.0D);
        final Predicate<Entity> predicate = EntitySelectors.getTeamCollisionPredicate(source);
        nearby.forEach(entity -> entity.boxReads = 0);
        final List<Entity> expected = world.getEntitiesInAABBexcluding(source, bounds, predicate);
        assertEquals(List.of(local), expected);
        assertTrue(nearby.stream().anyMatch(entity -> entity.boxReads > 0));
        nearby.forEach(entity -> entity.boxReads = 0);

        final List<Entity> actual = ClientEntityQueries.create().query(world.chunks, source, bounds, predicate);
        assertEquals(expected, actual);
        assertTrue(nearby.stream().allMatch(entity -> entity.boxReads == 0));
    }

    @Test
    void preservesChunkSectionAndPlayerInsertionOrderAsMembershipChanges() {
        final OracleWorld world = new OracleWorld(true);
        final Mob source = world.mob(0.0D, 40.0D, 0.0D);
        final Player first = world.player("first", true, 0.25D, 40.0D, 0.25D);
        final Player second = world.player("second", true, 0.5D, 40.0D, 0.5D);
        world.player("lower", true, 0.5D, 16.0D, 0.5D);
        world.player("negative", true, -0.5D, 64.0D, -0.5D);
        world.player("next_chunk", true, 16.25D, 40.0D, 0.5D);
        world.player("other_z", true, 0.25D, 40.0D, 16.25D);
        final AxisAlignedBB bounds = new AxisAlignedBB(-2, 0, -2, 18, 90, 18);
        final ClientEntityQueries queries = ClientEntityQueries.create();
        final Predicate<Entity> predicate = EntitySelectors.getTeamCollisionPredicate(source);
        final List<Entity> before = queries.query(world.chunks, source, bounds, predicate);
        assertEquals(world.getEntitiesInAABBexcluding(source, bounds, predicate), before);
        assertTrue(before.indexOf(first) < before.indexOf(second));

        final Chunk chunk = world.chunks.getLoadedChunk(0, 0);
        chunk.removeEntity(first);
        chunk.addEntity(first);
        final List<Entity> after = queries.query(world.chunks, source, bounds, predicate);
        assertEquals(world.getEntitiesInAABBexcluding(source, bounds, predicate), after);
        assertTrue(after.indexOf(second) < after.indexOf(first));
        assertTrue(before.indexOf(first) < before.indexOf(second));
    }

    @Test
    void preservesInclusivePaddingBoundariesNegativeCoordinatesAndActualChunkMembership() {
        final OracleWorld world = new OracleWorld(true);
        final Mob source = world.mob(0, 40, 0);
        final Player edge = world.player("edge", true, 16, 40, 0);
        final double maximum = 16.0D - World.MAX_ENTITY_RADIUS;
        edge.setEntityBoundingBox(new AxisAlignedBB(maximum - 0.25D, 40, -0.25D, 18, 42, 0.25D));
        final AxisAlignedBB positive = new AxisAlignedBB(-1, 39, -1, maximum, 43, 1);
        final Predicate<Entity> predicate = EntitySelectors.getTeamCollisionPredicate(source);
        final ClientEntityQueries queries = ClientEntityQueries.create();
        assertEquals(List.of(edge), world.getEntitiesInAABBexcluding(source, positive, predicate));
        assertEquals(world.getEntitiesInAABBexcluding(source, positive, predicate),
            queries.query(world.chunks, source, positive, predicate));

        final Player negative = world.player("negative_edge", true, -16, 40, 0);
        final double minimum = -16.0D + World.MAX_ENTITY_RADIUS;
        negative.setEntityBoundingBox(new AxisAlignedBB(-18, 40, -0.25D, minimum + 0.25D, 42, 0.25D));
        final AxisAlignedBB negativeBounds = new AxisAlignedBB(minimum, 39, -1, -1, 43, 1);
        assertEquals(world.getEntitiesInAABBexcluding(source, negativeBounds, predicate),
            queries.query(world.chunks, source, negativeBounds, predicate));
        assertTrue(queries.query(world.chunks, source, negativeBounds, predicate).contains(negative));

        world.chunks.loaded.remove(ChunkSource.key(-1, 0));
        assertEquals(world.getEntitiesInAABBexcluding(source, negativeBounds, predicate),
            queries.query(world.chunks, source, negativeBounds, predicate));
        assertFalse(queries.query(world.chunks, source, negativeBounds, predicate).contains(negative));

        edge.setPosition(96.5D, 40.0D, 0.5D);
        world.chunks.load(6, 0);
        final AxisAlignedBB moved = edge.getEntityBoundingBox().grow(0.5D);
        assertEquals(world.getEntitiesInAABBexcluding(source, moved, predicate),
            queries.query(world.chunks, source, moved, predicate));
        assertTrue(queries.query(world.chunks, source, moved, predicate).isEmpty());
    }

    @Test
    void keepsRealTeamRulesPushabilitySpectatorsAndRidingCandidates() {
        final OracleWorld world = new OracleWorld(true);
        final Mob source = world.mob(0, 40, 0);
        final Player own = world.player("own_team", true, 0.1D, 40, 0.1D);
        final Player other = world.player("other_team", true, 0.2D, 40, 0.2D);
        final Player remote = world.player("remote", false, 0.3D, 40, 0.3D);
        final ScorePlayerTeam sourceTeam = world.getScoreboard().createTeam("source_team");
        final ScorePlayerTeam otherTeam = world.getScoreboard().createTeam("other_team");
        source.team = sourceTeam;
        world.getScoreboard().addPlayerToTeam(own.getName(), sourceTeam.getName());
        world.getScoreboard().addPlayerToTeam(other.getName(), otherTeam.getName());
        world.getScoreboard().addPlayerToTeam(remote.getName(), sourceTeam.getName());
        final AxisAlignedBB bounds = source.getEntityBoundingBox().grow(1.0D);
        final ClientEntityQueries queries = ClientEntityQueries.create();
        for (Team.CollisionRule rule : new Team.CollisionRule[] {
            Team.CollisionRule.ALWAYS, Team.CollisionRule.NEVER, Team.CollisionRule.HIDE_FOR_OWN_TEAM
        }) {
            sourceTeam.setCollisionRule(rule);
            otherTeam.setCollisionRule(rule);
            assertEquivalent(world, queries, source, bounds);
        }
        sourceTeam.setCollisionRule(Team.CollisionRule.ALWAYS);
        otherTeam.setCollisionRule(Team.CollisionRule.ALWAYS);
        own.pushable = false;
        other.spectator = true;
        assertEquivalent(world, queries, source, bounds);
        own.pushable = true;
        other.spectator = false;
        own.riding = true;
        assertEquivalent(world, queries, source, bounds);
        assertTrue(queries.query(world.chunks, source, bounds,
            EntitySelectors.getTeamCollisionPredicate(source)).contains(own));

        final List<Entity> expectedCalls = new ArrayList<>();
        final Predicate<Entity> team = EntitySelectors.getTeamCollisionPredicate(own);
        final List<Entity> expected = world.getEntitiesInAABBexcluding(own, bounds,
            recordingPlayers(team, expectedCalls));
        final List<Entity> actualCalls = new ArrayList<>();
        assertEquals(expected, queries.query(world.chunks, own, bounds, recordingPlayers(team, actualCalls)));
        assertEquals(expectedCalls, actualCalls);
        assertFalse(actualCalls.contains(own));
    }

    @Test
    void nestedAndExceptionalPredicatesKeepTheirStateAndIndependentSnapshots() {
        final OracleWorld world = new OracleWorld(true);
        final Player excluded = world.player("excluded", true, 0, 40, 0);
        final Player first = world.player("first", true, 0.1D, 40, 0.1D);
        final Player second = world.player("second", true, 0.2D, 40, 0.2D);
        final AxisAlignedBB bounds = excluded.getEntityBoundingBox().grow(1.0D);
        final ClientEntityQueries queries = ClientEntityQueries.create();
        final List<List<Entity>> nested = new ArrayList<>();
        final List<Entity> result = queries.query(world.chunks, excluded, bounds, entity -> {
            if (entity == first) nested.add(queries.query(world.chunks, first, bounds, candidate -> candidate != second));
            return true;
        });
        assertEquals(List.of(first, second), result);
        assertEquals(List.of(List.of(excluded)), nested);

        final IllegalStateException failure = new IllegalStateException("predicate failed");
        assertSame(failure, assertThrows(IllegalStateException.class,
            () -> queries.query(world.chunks, excluded, bounds, entity -> { throw failure; })));
        final List<Entity> following = queries.query(world.chunks, first, bounds, entity -> true);
        assertEquals(List.of(excluded, second), following);
        assertNotSame(result, following);
        result.clear();
        assertEquals(List.of(excluded, second), following);
        assertEquals(List.of(first, second), queries.query(world.chunks, excluded, bounds, entity -> true));
    }

    @Test
    void routesOnlyWorldsWithTheClientEntryPointAndKeepsTheServerQuery() {
        final OracleWorld server = new OracleWorld(false);
        final Mob mob = server.mob(0, 40, 0);
        server.player("server_player", true, 0.1D, 40, 0.1D);
        final AxisAlignedBB bounds = mob.getEntityBoundingBox().grow(1.0D);
        final List<Entity> serverExpected = server.getEntitiesInAABBexcluding(null, bounds, entity -> true);
        assertTrue(serverExpected.contains(mob));
        assertEquals(serverExpected, ClientPushQuery.query(server, null, bounds, entity -> true));

        final OracleWorld otherClient = new OracleWorld(true);
        final Mob otherMob = otherClient.mob(0, 40, 0);
        assertEquals(List.of(otherMob), ClientPushQuery.query(otherClient, null, bounds, entity -> true));

        final ClientWorld client = new ClientWorld();
        final Mob source = client.mob(0, 40, 0);
        client.player("client_player", true, 0.1D, 40, 0.1D);
        final Predicate<Entity> team = EntitySelectors.getTeamCollisionPredicate(source);
        assertEquals(client.getEntitiesInAABBexcluding(source, bounds, team),
            ClientPushQuery.query(client, source, bounds, team));
        assertEquals(1, client.queries);
    }

    private static void assertEquivalent(OracleWorld world, ClientEntityQueries queries, Entity source,
                                         AxisAlignedBB bounds) {
        final Predicate<Entity> predicate = EntitySelectors.getTeamCollisionPredicate(source);
        assertEquals(world.getEntitiesInAABBexcluding(source, bounds, predicate),
            queries.query(world.chunks, source, bounds, predicate));
    }

    private static Predicate<Entity> recordingPlayers(Predicate<Entity> original, List<Entity> calls) {
        return entity -> {
            if (entity instanceof EntityPlayer) calls.add(entity);
            return original.apply(entity);
        };
    }

    private static class OracleWorld extends World {
        final ChunkSource chunks = new ChunkSource(this);

        OracleWorld(boolean client) {
            super(new SaveHandlerMP(), new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL,
                false, false, WorldType.DEFAULT), "ClientPushOracle"), new WorldProviderSurface(), new Profiler(), client);
            provider.setWorld(this);
        }

        Mob mob(double x, double y, double z) {
            final Mob entity = new Mob(this);
            entity.setPosition(x, y, z);
            add(entity);
            return entity;
        }

        Player player(String name, boolean local, double x, double y, double z) {
            final Player player = new Player(this, name, local);
            player.setPosition(x, y, z);
            add(player);
            playerEntities.add(player);
            return player;
        }

        private void add(Entity entity) {
            chunks.load(MathHelper.floor(entity.posX / 16), MathHelper.floor(entity.posZ / 16)).addEntity(entity);
            loadedEntityList.add(entity);
        }

        @Override
        public Chunk getChunk(int x, int z) {
            return chunks.provideChunk(x, z);
        }

        @Override
        protected IChunkProvider createChunkProvider() { return null; }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return chunks.getLoadedChunk(x, z) != null;
        }
    }

    private static final class ClientWorld extends OracleWorld implements ClientWorldEntityQueries {
        private final ClientEntityQueries candidates = ClientEntityQueries.create();
        int queries;

        ClientWorld() { super(true); }

        @Override
        public List<Entity> actinium$queryPushEntities(Entity excluded, AxisAlignedBB bounds,
                                                       Predicate<? super Entity> predicate) {
            queries++;
            return candidates.query(chunks, excluded, bounds, predicate);
        }
    }

    private static final class ChunkSource implements IChunkProvider {
        private final World world;
        final Map<Long, Chunk> loaded = new HashMap<>();

        ChunkSource(World world) { this.world = world; }

        Chunk load(int x, int z) {
            return loaded.computeIfAbsent(key(x, z), ignored -> new Chunk(world, x, z));
        }

        @Override
        public Chunk getLoadedChunk(int x, int z) { return loaded.get(key(x, z)); }

        @Override
        public Chunk provideChunk(int x, int z) {
            final Chunk chunk = getLoadedChunk(x, z);
            return chunk == null ? new EmptyChunk(world, x, z) : chunk;
        }

        @Override
        public boolean tick() { return false; }

        @Override
        public String makeString() { return "ClientPushOracle"; }

        @Override
        public boolean isChunkGeneratedAt(int x, int z) { return loaded.containsKey(key(x, z)); }

        static long key(int x, int z) { return (long) x << 32 ^ (z & 0xFFFFFFFFL); }
    }

    private static final class Player extends EntityPlayer {
        private final boolean local;
        boolean pushable = true;
        boolean spectator;
        boolean riding;

        Player(World world, String name, boolean local) {
            super(world, new GameProfile(UUID.randomUUID(), name));
            this.local = local;
        }

        @Override
        public boolean isUser() { return local; }

        @Override
        public boolean isSpectator() { return spectator; }

        @Override
        public boolean isCreative() { return false; }

        @Override
        public boolean canBePushed() { return pushable; }

        @Override
        public boolean isRiding() { return riding; }
    }

    private static final class Mob extends Entity {
        Team team;
        int boxReads;

        Mob(World world) { super(world); }

        @Override
        public AxisAlignedBB getEntityBoundingBox() {
            boxReads++;
            return super.getEntityBoundingBox();
        }

        @Override
        public boolean canBePushed() { return true; }

        @Override
        public Team getTeam() { return team; }

        @Override
        protected void entityInit() { }

        @Override
        protected void readEntityFromNBT(NBTTagCompound compound) { }

        @Override
        protected void writeEntityToNBT(NBTTagCompound compound) { }
    }
}

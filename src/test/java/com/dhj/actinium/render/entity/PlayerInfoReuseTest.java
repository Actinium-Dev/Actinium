package com.dhj.actinium.render.entity;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.world.GameType;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class PlayerInfoReuseTest {
    @Test
    void reusesResolvedLiveInfoAndReadsGameModeWithoutAnotherLookup() {
        final Connection connection = new Connection();
        final UUID id = UUID.randomUUID();
        final Info player = new Info(id);
        connection.put(id, player);
        final PlayerInfoReuse reuse = new PlayerInfoReuse();
        NetworkPlayerInfo existing = reuse.resolve(connection, connection.revision, id);
        assertSame(player, existing);
        for (GameType mode : GameType.values()) {
            player.mode(mode);
            existing = reuse.resolve(connection, connection.revision, id);
            assertSame(player, existing);
            assertEquals(mode, existing.getGameType());
        }
        assertEquals(1, connection.lookups);
    }

    @Test
    void replacementsRemovalAndReadditionRefreshTheSkinField() {
        final Connection connection = new Connection();
        final UUID id = UUID.randomUUID();
        final PlayerInfoReuse reuse = new PlayerInfoReuse();
        NetworkPlayerInfo existing = reuse.resolve(connection, connection.revision, id);
        assertNull(existing);
        assertNull(reuse.resolve(connection, connection.revision, id));
        assertEquals(1, connection.lookups);

        final Info first = new Info(id);
        connection.put(id, first);
        reuse.resolve(connection, connection.revision, id);
        existing = reuse.skinInfo(id, existing);
        assertSame(first, existing);
        final Info replacement = new Info(id);
        connection.put(id, replacement);
        reuse.resolve(connection, connection.revision, id);
        existing = reuse.skinInfo(id, existing);
        assertSame(replacement, existing);
        connection.remove(id);
        reuse.resolve(connection, connection.revision, id);
        existing = reuse.skinInfo(id, existing);
        assertNull(existing);
        assertNull(reuse.resolve(connection, connection.revision, id));
        connection.put(id, first);
        assertSame(first, reuse.resolve(connection, connection.revision, id));
        assertEquals(5, connection.lookups);
    }

    @Test
    void connectionAndRequestedUuidChangesInvalidatePreviousInfoEvenAtTheSameRevision() {
        final UUID profileId = UUID.randomUUID();
        final UUID entityId = UUID.randomUUID();
        final Connection first = new Connection();
        final Connection second = new Connection();
        final Info profile = new Info(profileId);
        final Info entity = new Info(entityId);
        final Info reconnected = new Info(profileId);
        first.put(profileId, profile);
        first.put(entityId, entity);
        second.put(profileId, reconnected);
        second.put(entityId, entity);
        final PlayerInfoReuse reuse = new PlayerInfoReuse();
        NetworkPlayerInfo existing = reuse.resolve(first, first.revision, profileId);
        assertSame(profile, existing);
        existing = reuse.resolve(first, first.revision, entityId);
        assertSame(entity, existing);
        existing = reuse.resolve(first, first.revision, profileId);
        assertSame(profile, existing);
        assertSame(reconnected, reuse.resolve(second, second.revision, profileId));
        assertEquals(3, first.lookups);
        assertEquals(1, second.lookups);
    }

    @Test
    void gameProfileLookupNeverReplacesTheSkinFieldWithAnotherEntityUuid() {
        final UUID profileId = UUID.randomUUID();
        final UUID entityId = UUID.randomUUID();
        final Connection connection = new Connection();
        final Info profile = new Info(profileId);
        final Info skin = new Info(entityId);
        connection.put(profileId, profile);
        connection.put(entityId, skin);
        final PlayerInfoReuse reuse = new PlayerInfoReuse();

        assertSame(profile, reuse.resolve(connection, connection.revision, profileId));
        assertSame(skin, reuse.skinInfo(entityId, skin));
        assertSame(profile, reuse.resolve(connection, connection.revision, profileId));
        assertSame(skin, reuse.skinInfo(entityId, skin));
        assertEquals(1, connection.lookups);

        assertSame(skin, reuse.resolve(connection, connection.revision, entityId));
        assertSame(skin, reuse.skinInfo(entityId, null));
        connection.remove(entityId);
        assertNull(reuse.resolve(connection, connection.revision, entityId));
        assertNull(reuse.skinInfo(entityId, skin));
        assertSame(profile, reuse.resolve(connection, connection.revision, profileId));
        assertSame(skin, reuse.skinInfo(entityId, skin));
    }

    @Test
    void infoProfileMustMatchBeforeTheSkinFieldIsUpdated() {
        final UUID requested = UUID.randomUUID();
        final Info original = new Info(requested);
        final Info mismatched = new Info(UUID.randomUUID());
        final Connection connection = new Connection();
        connection.put(requested, mismatched);
        final PlayerInfoReuse reuse = new PlayerInfoReuse();
        assertSame(mismatched, reuse.resolve(connection, connection.revision, requested));
        assertSame(original, reuse.skinInfo(requested, original));
    }

    @Test
    void nullProfileUuidRetainsMapLookupSemanticsAndNeverReplacesTheSkinField() {
        final UUID entityId = UUID.randomUUID();
        final Info skin = new Info(entityId);
        final Connection connection = new Connection();
        final PlayerInfoReuse reuse = new PlayerInfoReuse();
        assertNull(reuse.resolve(connection, connection.revision, null));
        assertNull(reuse.resolve(connection, connection.revision, null));
        assertSame(skin, reuse.skinInfo(entityId, skin));
        assertEquals(1, connection.lookups);

        final Info profile = new Info(null);
        connection.put(null, profile);
        assertSame(profile, reuse.resolve(connection, connection.revision, null));
        assertSame(profile, reuse.resolve(connection, connection.revision, null));
        assertSame(skin, reuse.skinInfo(entityId, skin));
        assertEquals(2, connection.lookups);
    }

    private static final class Connection extends NetHandlerPlayClient {
        private final Map<UUID, NetworkPlayerInfo> entries = new HashMap<>();
        private long revision;
        private int lookups;

        private Connection() {
            super(null, null, null, new GameProfile(UUID.randomUUID(), "probe"));
        }

        private void put(UUID id, NetworkPlayerInfo info) {
            entries.put(id, info);
            revision++;
        }

        private void remove(UUID id) {
            entries.remove(id);
            revision++;
        }

        @Override
        public NetworkPlayerInfo getPlayerInfo(UUID id) {
            lookups++;
            return entries.get(id);
        }
    }

    private static final class Info extends NetworkPlayerInfo {
        private Info(UUID id) {
            super(new GameProfile(id, "probe"));
        }

        private void mode(GameType mode) {
            setGameType(mode);
        }
    }
}

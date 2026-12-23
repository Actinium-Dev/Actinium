package com.gtnewhorizons.angelica.rendering.particles;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.client.particle.ParticleFirework;
import net.minecraft.client.particle.ParticleSpell;
import net.minecraft.util.EnumParticleTypes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ParticleIdsTest {
    @Test
    void distinguishesFactoryTypesThatShareAClass() {
        assertEquals(new NamespacedId("effect"), ParticleIds.directName(ParticleSpell.class));
        assertEquals(new NamespacedId("instant_effect"), ParticleIds.factoryName(EnumParticleTypes.SPELL_INSTANT.getParticleID()));
        assertEquals(new NamespacedId("entity_effect"), ParticleIds.factoryName(EnumParticleTypes.SPELL_MOB.getParticleID()));
        assertEquals(new NamespacedId("witch"), ParticleIds.factoryName(EnumParticleTypes.SPELL_WITCH.getParticleID()));
        assertEquals(new NamespacedId("firework"), ParticleIds.directName(ParticleFirework.Spark.class));
        assertEquals(new NamespacedId("flash"), ParticleIds.directName(ParticleFirework.Overlay.class));
        assertNull(ParticleIds.factoryName(Integer.MAX_VALUE));
    }

    @Test
    void retainsTheBlockIdWhenThePackOmitsTheParticleName() {
        final var ids = new Object2IntOpenHashMap<NamespacedId>();
        final var block = ParticleIds.factoryName(EnumParticleTypes.BLOCK_DUST.getParticleID());
        final var fallingDust = ParticleIds.factoryName(EnumParticleTypes.FALLING_DUST.getParticleID());
        ids.put(new NamespacedId("block"), 32768);
        final int dust = ParticleIds.resolve(ids, block, 65534);
        final int falling = ParticleIds.resolve(ids, fallingDust, 17);
        assertEquals(32768, ParticleIds.particleId(dust));
        assertEquals(65534, ParticleIds.blockId(dust));
        assertEquals(-1, ParticleIds.particleId(falling));
        assertEquals(17, ParticleIds.blockId(falling));
        final int missing = ParticleIds.resolve(ids, null, -1);
        assertEquals(-1, ParticleIds.particleId(missing));
        assertEquals(-1, ParticleIds.blockId(missing));
    }
}

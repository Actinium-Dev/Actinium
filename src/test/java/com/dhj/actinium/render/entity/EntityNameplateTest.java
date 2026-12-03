package com.dhj.actinium.render.entity;

import net.minecraft.entity.Entity;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EntityNameplateTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void matchesVanillaEligibilityAndSkipsUnpointedCustomNameQueries() {
        final Probe entity = new Probe();
        for (boolean forced : new boolean[]{false, true}) {
            for (boolean named : new boolean[]{false, true}) {
                for (boolean pointed : new boolean[]{false, true}) {
                    entity.forced = forced;
                    entity.named = named;
                    entity.queries = 0;
                    assertEquals(forced || named && pointed,
                        EntityNames.hasNameplateCandidate(entity, pointed ? entity : null));
                    assertEquals(!forced && pointed ? 1 : 0, entity.queries);
                }
            }
        }
    }

    private static final class Probe extends Entity {
        boolean forced, named;
        int queries;

        Probe() {
            super(null);
        }

        @Override
        public boolean getAlwaysRenderNameTagForRender() {
            return forced;
        }

        @Override
        public boolean hasCustomName() {
            queries++;
            return named;
        }

        @Override
        protected void entityInit() {
        }

        @Override
        protected void readEntityFromNBT(NBTTagCompound compound) {
        }

        @Override
        protected void writeEntityToNBT(NBTTagCompound compound) {
        }
    }
}

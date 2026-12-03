package com.gtnewhorizons.angelica.rendering;

import com.dhj.actinium.mixinterface.features.iris.LivingEntityLayerAccess;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.entity.layers.LayerCreeperCharge;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeferredEntityOverlayTest {
    private static final LivingEntityLayerAccess RENDERER = new LivingEntityLayerAccess() {
        public ModelBase actinium$getMainModel() {
            throw new AssertionError();
        }

        public boolean actinium$isRenderOutline() {
            return false;
        }

        public boolean actinium$setBrightness(EntityLivingBase entity, float partialTicks, boolean combine) {
            throw new AssertionError();
        }

        public void actinium$unsetBrightness() {
            throw new AssertionError();
        }
    };

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static DeferredEntityOverlay.LayerAction begin(LayerRenderer<?> layer, EntityLivingBase entity) {
        return DeferredEntityOverlay.beginLayer(RENDERER, layer, entity, 0, 0, 0, 0, 0, 0, 1);
    }

    @Test
    void inactiveBuiltinSkipsButSubclassStillRuns() {
        final CountingCreeper entity = new CountingCreeper();
        entity.queries = 0;
        assertEquals(DeferredEntityOverlay.LayerAction.SKIP, begin(new LayerCreeperCharge(null), entity));
        assertEquals(1, entity.queries);
        assertEquals(DeferredEntityOverlay.LayerAction.RUN, begin(new CustomCharge(), entity));
    }

    @Test
    void lateRegistrationInvalidatesCachedMissesAndInheritedRulesRemainAvailable() {
        assertFalse(DeferredEntityOverlay.isRegistered(CustomLayer.class));
        DeferredEntityOverlay.register(CustomLayer.class, entity -> false);
        assertTrue(DeferredEntityOverlay.isRegistered(CustomLayer.class));
        assertTrue(DeferredEntityOverlay.isRegistered(CustomLayerChild.class));
        assertEquals(DeferredEntityOverlay.LayerAction.RUN, begin(new CustomLayerChild(), null));
    }

    private static final class CountingCreeper extends EntityCreeper {
        int queries;

        CountingCreeper() {
            super(null);
        }

        @Override
        public boolean getPowered() {
            queries++;
            return false;
        }
    }

    private static final class CustomCharge extends LayerCreeperCharge {
        CustomCharge() {
            super(null);
        }
    }

    private static class CustomLayer implements LayerRenderer<EntityLivingBase> {
        public void doRenderLayer(EntityLivingBase entity, float swing, float amount, float partial,
                                  float age, float yaw, float pitch, float scale) {
            throw new AssertionError();
        }

        public boolean shouldCombineTextures() {
            return false;
        }
    }

    private static final class CustomLayerChild extends CustomLayer {
    }
}

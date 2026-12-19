package com.gtnewhorizons.angelica.api.shadows;

import net.coderbot.iris.pipeline.ShadowRenderer;
import net.coderbot.iris.shadows.ShadowRenderingState;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Objects;

/** Registration is thread-safe. Query the current shadow pass on the render thread. */
public final class ShadowCasters {
    private static volatile ShadowCaster[] casters = new ShadowCaster[0];
    private static ShadowStage currentStage;

    private ShadowCasters() {
    }

    /** Adds an instance once, in registration order. Changes take effect at the next stage. */
    public static synchronized void register(ShadowCaster caster) {
        Objects.requireNonNull(caster, "caster");
        for (ShadowCaster existing : casters) {
            if (existing == caster) return;
        }
        ShadowCaster[] next = Arrays.copyOf(casters, casters.length + 1);
        next[casters.length] = caster;
        casters = next;
    }

    /** Removes this instance without interrupting an active dispatch. */
    public static synchronized void unregister(ShadowCaster caster) {
        Objects.requireNonNull(caster, "caster");
        ShadowCaster[] previous = casters;
        for (int index = 0; index < previous.length; index++) {
            if (previous[index] == caster) {
                ShadowCaster[] next = Arrays.copyOf(previous, previous.length - 1);
                System.arraycopy(previous, index + 1, next, index, next.length - index);
                casters = next;
                return;
            }
        }
    }

    /** Whether any caster needs shadow draw state. */
    public static boolean hasCasters() {
        return casters.length != 0;
    }

    /** Whether the shader pack is rendering its shadow map, including built-in draws. */
    public static boolean isRenderingShadows() {
        return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
    }

    /** Returns the stage of the active callback, or null outside caster dispatch. */
    @Nullable
    public static ShadowStage currentStage() {
        return currentStage;
    }

    /** Whether the current pack requests all block entities in this pass. */
    public static boolean shadowsBlockEntities() {
        return ShadowRenderer.shadowsBlockEntities();
    }

    /** The independent shadowLightBlockEntities directive for this pass. */
    public static boolean shadowsLightBlockEntities() {
        return ShadowRenderer.shadowsLightBlockEntities();
    }

    /** Shadow renderer entry point. Iteration retains the snapshot even if a callback unregisters. */
    public static void renderAll(ShadowStage stage, double cameraX, double cameraY, double cameraZ, float partialTicks) {
        ShadowStage previous = currentStage;
        currentStage = Objects.requireNonNull(stage, "stage");
        try {
            for (ShadowCaster caster : casters) {
                caster.renderShadow(stage, cameraX, cameraY, cameraZ, partialTicks);
            }
        } finally {
            currentStage = previous;
        }
    }
}

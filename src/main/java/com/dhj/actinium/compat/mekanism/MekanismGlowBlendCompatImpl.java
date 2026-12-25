package com.dhj.actinium.compat.mekanism;

import com.gtnewhorizons.angelica.glsm.states.BlendState;
import net.coderbot.iris.apiimpl.IrisApiV0Impl;
import net.coderbot.iris.gl.blending.BlendModeStorage;
import org.lwjgl.opengl.GL11;

/** Applies Mekanism's deferred alpha blend only while its glow geometry is being rendered. */
final class MekanismGlowBlendCompatImpl implements MekanismGlowBlendCompat {
    private final ThreadLocal<BlendStack> scopes = ThreadLocal.withInitial(BlendStack::new);

    @Override
    public void begin() {
        begin(IrisApiV0Impl.INSTANCE.isShaderPackInUse());
    }

    void begin(boolean shaderPackInUse) {
        BlendStack stack = scopes.get();
        boolean applyOverride = shaderPackInUse && BlendModeStorage.isBlendLocked()
            && BlendModeStorage.ENABLE_LAYER.getVanilla();
        if (applyOverride) {
            // The saved vanilla function remains authoritative after the dirty flag clears.
            BlendModeStorage.FUNC_LAYER.readVanilla(stack.requested);
            applyOverride = isMekanismAlphaBlend(stack.requested);
        }
        if (!applyOverride && stack.active == null) return;

        // Reuse only the outer snapshot. A nested glow must never overwrite its parent.
        BlendScope scope = stack.active == null ? stack.outer : new BlendScope(stack.active);
        scope.overrideApplied = applyOverride;
        if (applyOverride) {
            scope.shaderBlend.apply(stack.requested);
        }
        stack.active = scope;
    }

    @Override
    public void end() {
        BlendStack stack = scopes.get();
        BlendScope scope = stack.active;
        if (scope == null) return;
        try {
            if (scope.overrideApplied) {
                scope.shaderBlend.restore();
            }
        } finally {
            stack.active = scope.parent;
        }
    }

    private static boolean isMekanismAlphaBlend(BlendState blend) {
        boolean usesSourceAlpha = blend.getSrcRgb() == GL11.GL_SRC_ALPHA
            && blend.getDstRgb() == GL11.GL_ONE_MINUS_SRC_ALPHA;
        boolean usesStandardAlphaFactors = blend.getSrcAlpha() == GL11.GL_SRC_ALPHA
            && blend.getDstAlpha() == GL11.GL_ONE_MINUS_SRC_ALPHA;
        boolean usesSeparateAlphaFactors = blend.getSrcAlpha() == GL11.GL_ONE
            && blend.getDstAlpha() == GL11.GL_ZERO;
        return usesSourceAlpha && (usesStandardAlphaFactors || usesSeparateAlphaFactors);
    }

    private static final class BlendStack {
        final BlendState requested = new BlendState();
        final BlendScope outer = new BlendScope(null);
        BlendScope active;
    }

    private static final class BlendScope {
        final BlendScope parent;
        final BlendModeStorage.TemporaryBlend shaderBlend = new BlendModeStorage.TemporaryBlend();
        boolean overrideApplied;

        BlendScope(BlendScope parent) {
            this.parent = parent;
        }
    }
}

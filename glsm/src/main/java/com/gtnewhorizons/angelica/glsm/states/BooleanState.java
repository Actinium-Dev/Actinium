package com.gtnewhorizons.angelica.glsm.states;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareDiscoveryBridge;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareQuirk;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureChanges;
import lombok.Getter;
import org.lwjgl.opengl.GL11;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public class BooleanState implements ISettableState<BooleanState> {
    protected final int glCap;
    protected final boolean ffpStateOnly;

    @Getter protected boolean enabled;
    protected boolean stateUnknown;

    public BooleanState(int glCap) {
        this(glCap, false);
    }

    public BooleanState(int glCap, boolean ffpStateOnly) {
        this.glCap = glCap;
        this.ffpStateOnly = ffpStateOnly;
    }

    public void setUnknownState() {
        stateUnknown = true;
    }

    /** Allows observations to distinguish an uninitialized cache value from a known state. */
    public boolean isStateKnown() {
        return !stateUnknown;
    }

    protected boolean tracksStateWhenCacheBypassed() {
        return RenderSystem.isRasterCapabilityEmulated(glCap);
    }

    protected boolean forwardsToBackend() {
        return !ffpStateOnly && !RenderSystem.isRasterCapabilityEmulated(glCap);
    }

    /** Re-applies the cached enable state to the backend; used when replaying state onto a fresh GL context. */
    public void applyToBackend() {
        if (!forwardsToBackend()) return;
        if (enabled) {
            RENDER_BACKEND.enable(glCap);
        } else {
            RENDER_BACKEND.disable(glCap);
        }
    }

    public void disable() {
        this.setEnabled(false);
    }

    public void enable() {
        this.setEnabled(true);
    }

    public void setEnabled(boolean enabled) {
        setEnabled(GLStateManager.ctx(), enabled, GLStateManager.shouldBypassCache());
    }

    /** Applies a capability write using its owning context and the caller's cache decision. */
    protected void setEnabled(GLContextState glCtx, boolean enabled, boolean bypass) {
        boolean amdBlendResync = this.glCap == GL11.GL_BLEND
                && glCtx.poppingAttributes
                && HardwareDiscoveryBridge.isQuirkEnabled(HardwareQuirk.AMD_POP_ATTRIB_BLEND_RESYNC, GLStateManager.vendorIsAMD());
        if (stateUnknown || bypass || enabled != this.enabled || amdBlendResync) {
            boolean previous = this.enabled;
            if (stateUnknown || enabled != this.enabled) glCtx.invalidateModelDrawInputs();
            GLStateManager.beforeUncapturedCapabilityChange(glCap);
            stateUnknown = false;
            if (!bypass || tracksStateWhenCacheBypassed()) {
                this.enabled = enabled;
                onEnabledChanged();
            }
            final boolean forwarded = forwardsToBackend();
            if (forwarded) {
                if (enabled) {
                    RENDER_BACKEND.enable(this.glCap);
                } else {
                    RENDER_BACKEND.disable(this.glCap);
                }
            }
            CaptureChanges.capability(glCap, previous, enabled, forwarded);
        }
    }

    protected void onEnabledChanged() {}

    @Override
    public BooleanState set(BooleanState state) {
        this.enabled = state.enabled;
        return this;
    }

    @Override
    public boolean sameAs(Object state) {
        if (this == state) return true;
        if (!(state instanceof BooleanState booleanState)) return false;
        return enabled == booleanState.enabled;
    }

    @Override
    public BooleanState copy() {
        return new BooleanState(this.glCap).set(this);
    }
}

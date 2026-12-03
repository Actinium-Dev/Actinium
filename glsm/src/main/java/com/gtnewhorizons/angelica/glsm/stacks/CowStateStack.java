package com.gtnewhorizons.angelica.glsm.stacks;

import com.gtnewhorizon.gtnhlib.client.renderer.stacks.IStateStack;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLStateManager;

public interface CowStateStack<T> extends IStateStack<T> {
    CowDepths cowDepths();

    void captureSlot(int slot);

    void restoreSlot(int slot);

    boolean slotChanged(int slot);

    /** Compares the effective draw inputs before restoring a saved state. */
    default boolean modelInputsChanged(int slot) {
        return slotChanged(slot);
    }

    default int stackId() {
        return cowDepths().id;
    }

    default void setStackId(int id) {
        cowDepths().id = id;
    }

    default int restoreBit() {
        return cowDepths().restoreBit;
    }

    default int restoreUnit() {
        return cowDepths().restoreUnit;
    }

    default boolean topSlotChanged() {
        return false;
    }

    @Override
    default int pushDepth() {
        return GLStateManager.getAttribDepth();
    }

    @Override
    default void beforeModify() {
        beforeModify(GLStateManager.ctx());
    }

    /** Captures a change using the context already resolved by the caller. */
    default void beforeModify(GLContextState glCtx) {
        final CowDepths depths = cowDepths();
        final int depth = glCtx.attribDepth;
        if (depth == 0 || depths.claimedAt(depth) || !glCtx.savesState(stackId())) return;
        captureSlot(depths.claim(depth));
        GLSMAttribStack.registerModifiedState(glCtx, stackId());
    }

    @Override
    default boolean isEmpty() {
        return cowDepths().isEmpty();
    }

    default void drain() {
        int slot;
        while ((slot = cowDepths().pop()) >= 0) {
            CowDispatch.invalidateModelDrawInputs(this, slot);
            restoreSlot(slot);
        }
    }

    @SuppressWarnings("unchecked")
    @Override
    default T push() {
        captureSlot(cowDepths().claimUnconditional());
        return (T) this;
    }

    @SuppressWarnings("unchecked")
    @Override
    default T pop() {
        final int slot = cowDepths().pop();
        if (slot < 0) {
            throw new IllegalStateException("Stack underflow");
        }
        CowDispatch.invalidateModelDrawInputs(this, slot);
        restoreSlot(slot);
        return (T) this;
    }
}

package com.gtnewhorizons.angelica.glsm.stacks;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.states.TextureBinding;

public final class TextureBindingStack extends TextureBinding implements CowStateStack<TextureBindingStack> {
    private final TextureBinding[] stack;
    private final CowDepths cow;
    private int dirtyTargets;

    public TextureBindingStack(int id, int unit) {
        cow = new CowDepths(StateSet.R_TEXTURE, unit);
        cow.id = id;
        stack = new TextureBinding[GLStateManager.STATE_SLOTS];
    }

    @Override
    public CowDepths cowDepths() {
        return cow;
    }

    @Override
    public boolean slotChanged(int slot) {
        return lastSlot != stack[slot].lastSlot() || changedSlots(stack[slot], slot == GLStateManager.RETAINED_SLOT) != 0;
    }

    @Override
    public void captureSlot(int slot) {
        final TextureBinding saved = stack[slot];
        if (saved == null) stack[slot] = copy();
        else saved.set(this);
    }

    @Override
    public void restoreSlot(int slot) {
        final TextureBinding saved = stack[slot];
        final int changed = changedSlots(saved, slot == GLStateManager.RETAINED_SLOT);
        for (int targets = changed; targets != 0; targets &= targets - 1) {
            final int target = Integer.numberOfTrailingZeros(targets);
            setBindingAt(target, saved.getBindingAt(target));
        }
        lastSlot = saved.lastSlot();
        dirtyTargets |= changed;
    }

    @Override
    public boolean topSlotChanged() {
        return !cow.isEmpty() && slotChanged(cow.top());
    }

    @Override
    public int stackId() {
        return cow.id;
    }

    public void markDirtyTargets(int targets) {
        dirtyTargets |= targets;
    }

    public int dirtyTargets() { return dirtyTargets; }

    public boolean needsReplay(int slot) {
        return (dirtyTargets & (1 << slot)) != 0;
    }

    public void markApplied(int slot) {
        dirtyTargets &= ~(1 << slot);
    }

    public int takeDirtyTargets() {
        final int targets = dirtyTargets;
        dirtyTargets = 0;
        return targets;
    }

    public void forgetSavedName(int id) {
        for (TextureBinding saved : stack) {
            if (saved != null) saved.clear(saved.slotsHolding(id));
        }
    }
}

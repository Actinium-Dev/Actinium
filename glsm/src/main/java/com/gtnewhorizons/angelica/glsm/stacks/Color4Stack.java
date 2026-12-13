package com.gtnewhorizons.angelica.glsm.stacks;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.Color4;

public final class Color4Stack extends Color4 implements CowStateStack<Color4Stack> {
    protected final Color4[] stack;
    private CowDepths cow = new CowDepths();
    private final boolean[] savedReset = new boolean[GLStateManager.STATE_SLOTS];
    private boolean reset;

    public Color4Stack(int id) {
        cow.id = id;
        stack = new Color4[GLStateManager.STATE_SLOTS];
        for (int i = 0; i < GLStateManager.STATE_SLOTS; i++) {
            stack[i] = new Color4();
        }
    }

    public Color4Stack(int id, Color4 color4) {
        this(id);
        set(color4);
    }

    /** A reset forces the next glColor call even when the rendered color stays white. */
    public boolean isReset() {
        return reset;
    }

    public void setCurrent(float red, float green, float blue, float alpha, boolean reset) {
        this.red = red;
        this.green = green;
        this.blue = blue;
        this.alpha = alpha;
        this.reset = reset;
    }

    public Color4Stack restoreBit(int bit) {
        final int id = cow.id;
        cow = new CowDepths(bit);
        cow.id = id;
        return this;
    }

    @Override
    public CowDepths cowDepths() {
        return cow;
    }

    @Override
    public boolean slotChanged(int slot) {
        return reset != savedReset[slot] || modelInputsChanged(slot);
    }

    @Override
    public boolean modelInputsChanged(int slot) {
        return !sameAs(stack[slot]);
    }

    @Override
    public void captureSlot(int slot) {
        stack[slot].set(this);
        savedReset[slot] = reset;
    }

    @Override
    public void restoreSlot(int slot) {
        set(stack[slot]);
        reset = savedReset[slot];
    }

    @Override
    public boolean topSlotChanged() {
        return !cow.isEmpty() && slotChanged(cow.top());
    }

    @Override
    public int stackId() {
        return cow.id;
    }
}

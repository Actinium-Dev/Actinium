package com.gtnewhorizons.angelica.glsm.states;

import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;

public class TextureBinding implements ISettableState<TextureBinding> {
    private final int[] bindings = new int[TextureTargets.TARGET_COUNT];
    protected int lastSlot = TextureTargets.TEXTURE_2D;
    private int occupiedSlots;
    private TextureInfo info2D;

    public int lastSlot() { return lastSlot; }
    public int getTarget() { return TextureTargets.target(lastSlot); }
    public int getBinding() { return bindings[lastSlot]; }
    public int getBinding2D() { return bindings[TextureTargets.TEXTURE_2D]; }
    public int getBindingAt(int slot) { return bindings[slot]; }
    public int occupiedSlots() { return occupiedSlots; }

    public void setBinding(int binding) {
        setBindingAt(lastSlot, binding);
    }

    public void setBinding(int binding, int target) {
        lastSlot = TextureTargets.index(target);
        setBindingAt(lastSlot, binding);
    }

    protected void setBindingAt(int slot, int binding) {
        bindings[slot] = binding;
        if (binding == 0) occupiedSlots &= ~(1 << slot);
        else occupiedSlots |= 1 << slot;
        if (slot == TextureTargets.TEXTURE_2D) info2D = null;
    }

    public int slotsHolding(int id) {
        int found = 0;
        for (int slots = occupiedSlots; slots != 0; slots &= slots - 1) {
            final int slot = Integer.numberOfTrailingZeros(slots);
            if (bindings[slot] == id) found |= 1 << slot;
        }
        return found;
    }

    public void clear(int slots) {
        for (; slots != 0; slots &= slots - 1) setBindingAt(Integer.numberOfTrailingZeros(slots), 0);
    }

    public TextureInfo getOrResolveInfo() {
        if (info2D == null) info2D = TextureInfoCache.INSTANCE.getInfo(getBinding2D());
        return info2D;
    }

    @Override
    public TextureBinding set(TextureBinding state) {
        System.arraycopy(state.bindings, 0, bindings, 0, bindings.length);
        lastSlot = state.lastSlot;
        occupiedSlots = state.occupiedSlots;
        info2D = null;
        return this;
    }

    protected int changedSlots(TextureBinding saved, boolean full) {
        int changed = 0;
        for (int slots = occupiedSlots | saved.occupiedSlots; slots != 0; slots &= slots - 1) {
            final int slot = Integer.numberOfTrailingZeros(slots);
            if ((full || TextureTargets.savedByTextureBit(slot)) && bindings[slot] != saved.bindings[slot]) changed |= 1 << slot;
        }
        return changed;
    }

    @Override
    public boolean sameAs(Object state) {
        return this == state || state instanceof TextureBinding other && lastSlot == other.lastSlot && changedSlots(other, true) == 0;
    }

    @Override
    public TextureBinding copy() {
        return new TextureBinding().set(this);
    }
}

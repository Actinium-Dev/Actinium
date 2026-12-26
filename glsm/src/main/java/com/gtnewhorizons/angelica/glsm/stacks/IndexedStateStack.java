package com.gtnewhorizons.angelica.glsm.stacks;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Saves indexed writes separately from the global state inherited by other draw buffers. */
public final class IndexedStateStack<T> implements CowStateStack<IndexedStateStack<T>> {
    private final CowDepths cow;
    private final Int2ObjectOpenHashMap<T> overrides = new Int2ObjectOpenHashMap<>();
    private final List<Int2ObjectOpenHashMap<T>> slots = new ArrayList<>(
        Collections.nCopies(GLStateManager.STATE_SLOTS, null));

    public IndexedStateStack(int id, int restoreBit) {
        cow = new CowDepths(restoreBit);
        cow.id = id;
    }

    public T get(int index) {
        return overrides.get(index);
    }

    public boolean hasOverrides() {
        return !overrides.isEmpty();
    }

    public void set(int index, T value) {
        if (Objects.equals(overrides.get(index), value)) return;
        beforeModify();
        overrides.put(index, value);
    }

    public void resetOverrides() {
        if (hasOverrides()) {
            beforeModify();
            overrides.clear();
        }
    }

    public Int2ObjectMap.FastEntrySet<T> entries() {
        return overrides.int2ObjectEntrySet();
    }

    @Override
    public CowDepths cowDepths() {
        return cow;
    }

    @Override
    public void captureSlot(int slot) {
        if (!hasOverrides()) {
            slots.set(slot, null);
        } else {
            Int2ObjectOpenHashMap<T> saved = slots.get(slot);
            if (saved == null) {
                saved = new Int2ObjectOpenHashMap<>();
                slots.set(slot, saved);
            }
            saved.clear();
            saved.putAll(overrides);
        }
    }

    @Override
    public void restoreSlot(int slot) {
        overrides.clear();
        final Int2ObjectOpenHashMap<T> saved = slots.get(slot);
        if (saved != null) overrides.putAll(saved);
    }

    @Override
    public boolean slotChanged(int slot) {
        final Int2ObjectOpenHashMap<T> saved = slots.get(slot);
        return saved == null ? hasOverrides() : !overrides.equals(saved);
    }

    @Override
    public boolean topSlotChanged() {
        return !cow.isEmpty() && slotChanged(cow.top());
    }
}

package com.dhj.actinium.render.entity;

import java.util.Map;

/** Provides unboxed reads from the same Map used for entity metadata updates and collection views. */
public interface EntityDataMap<V> extends Map<Integer, V> {
    /** Returns the current entry for an ID, or null when that ID is absent or mapped to null. */
    V get(int id);
}

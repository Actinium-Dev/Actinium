package com.gtnewhorizons.angelica.glsm;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

/**
 * Stores compat uniform state by linked OpenGL program identifier.
 *
 * <p>Program locations are valid for every shared GL context, while upload generations are only mutated by the
 * cache-owning context. Lifecycle tokens prevent a completed lookup from publishing locations after the program has
 * been relinked or deleted on another shared context.</p>
 */
final class CompatProgramUniformStates {

    private final Int2ObjectOpenHashMap<CompatProgramUniformState> states = new Int2ObjectOpenHashMap<>();
    private final Int2IntOpenHashMap aliases = new Int2IntOpenHashMap();
    private final Int2LongOpenHashMap lifecycleEpochs = new Int2LongOpenHashMap();
    private long nextLifecycleEpoch;

    /** Retire the name while contexts still drawing with the previous executable retain their own reference. */
    synchronized long invalidate(int program) {
        states.remove(program);
        aliases.remove(program);
        long lifecycleEpoch = ++nextLifecycleEpoch;
        lifecycleEpochs.put(program, lifecycleEpoch);
        return lifecycleEpoch;
    }

    /**
     * Stores locations from a successful link when the program exposes at least one compat uniform and has not been
     * invalidated since its locations were queried.
     *
     * @param lifecycleEpoch returned before the link began
     * @param locations in {@link CompatUniformManager} index order
     */
    CompatProgramUniformState storeLinkedProgram(int program, long lifecycleEpoch, int[] locations) {
        return storeLinkedProgram(program, lifecycleEpoch, locations, 0);
    }

    synchronized CompatProgramUniformState storeLinkedProgram(int program, long lifecycleEpoch, int[] locations, int uniformAliases) {
        if (lifecycleEpochs.getOrDefault(program, 0L) != lifecycleEpoch) {
            return null;
        }

        if (uniformAliases != 0) aliases.put(program, uniformAliases);
        for (int location : locations) {
            if (location != -1) {
                CompatProgramUniformState state = new CompatProgramUniformState(locations);
                states.put(program, state);
                return state;
            }
        }
        return null;
    }

    synchronized int uniformAliases(int program) {
        return aliases.get(program);
    }

    /**
     * Gets the location and upload state for a program.
     *
     * @return {@code null} when the program has no compat uniforms
     */
    synchronized CompatProgramUniformState get(int program) {
        return states.get(program);
    }

    /**
     * Reports whether a linked program currently has cached compat locations.
     */
    synchronized boolean contains(int program) {
        return states.containsKey(program);
    }
}

package com.gtnewhorizons.angelica.spirv.link;

import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

/** Defines the descriptor sets and binding numbers required by a rendering backend. */
public interface BindingPolicy<M> {

    /** Applies backend-specific SPIR-V edits before SPIRV-Cross inspects the module. */
    default void prepareModule(ByteBuffer spirv) {}

    /** Maps SPIR-V resource IDs to backend bindings and records the original GL slots. */
    BindingAssignment<M> assign(long compiler, long resources, MemoryStack stack, int glShaderType);

    /** Supplies the empty backend layout when SPIRV-Cross cannot inspect the module. */
    M emptyMap();
}

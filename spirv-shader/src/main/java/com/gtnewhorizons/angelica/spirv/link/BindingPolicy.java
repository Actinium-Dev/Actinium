package com.gtnewhorizons.angelica.spirv.link;

import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

/** Defines the descriptor sets and binding numbers required by a rendering backend. */
public interface BindingPolicy<M> {

    /** Applies backend-specific SPIR-V edits before SPIRV-Cross inspects the module. */
    default void prepareModule(ByteBuffer spirv) {}

    /** Binds source-level layout declarations to this module before the SPIR-V is inspected. */
    default BindingPolicy<M> forStage(ByteBuffer spirv, String source) {
        return this;
    }

    /** Linkers that assign explicit locations need the complete declaration even if a stage reads only one member. */
    default boolean preserveDeclarations() {
        return false;
    }

    /** Maps SPIR-V resource IDs to backend bindings and records the original GL slots. */
    BindingAssignment<M> assign(long compiler, long resources, MemoryStack stack, int glShaderType);

    /** Supplies the empty backend layout when SPIRV-Cross cannot inspect the module. */
    M emptyMap();
}

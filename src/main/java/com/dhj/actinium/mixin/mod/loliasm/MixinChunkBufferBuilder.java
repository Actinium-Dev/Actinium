package com.dhj.actinium.mixin.mod.loliasm;

import com.dhj.actinium.render.terrain.compile.ChunkBufferBuilder;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = ChunkBufferBuilder.class, remap = false)
abstract class MixinChunkBufferBuilder {
    // LoliASM calls IStateful.register virtually from the BufferBuilder constructor.
    // Only the mesh worker may finish its buffer, even during client crash recovery.
    public void register() {
        // Exclude this subclass from the client-thread reset registry.
    }
}

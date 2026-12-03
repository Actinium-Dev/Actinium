package com.dhj.actinium.mixin.core.vertex;

import com.dhj.actinium.render.vertex.FastVertexLayout;
import com.dhj.actinium.render.vertex.FastVertexLayoutCalculator;
import com.dhj.actinium.render.vertex.VertexWriter;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Refreshes the immediate vertex layout when a format's elements change. */
@Mixin(VertexFormat.class)
public abstract class MixinVertexFormat implements FastVertexLayout {
    @Final
    @Shadow
    private List<VertexFormatElement> elements;

    @Unique
    private int[] actinium$offsets = new int[0];

    @Unique
    private int[] actinium$nextIndices = new int[0];

    @Unique
    private VertexWriter[] actinium$writers = new VertexWriter[0];

    @Inject(method = "addElement", at = @At("TAIL"))
    private void actinium$rebuildLayout(VertexFormatElement element,
                                        CallbackInfoReturnable<VertexFormat> cir) {
        FastVertexLayoutCalculator.Layout layout =
            FastVertexLayoutCalculator.compute(this.elements);
        this.actinium$offsets = layout.offsets();
        this.actinium$nextIndices = layout.nextIndices();
        this.actinium$writers = layout.writers();
    }

    @Inject(method = "clear", at = @At("TAIL"))
    private void actinium$clearLayout(CallbackInfo ci) {
        this.actinium$offsets = new int[0];
        this.actinium$nextIndices = new int[0];
        this.actinium$writers = new VertexWriter[0];
    }

    @Override
    public int[] actinium$offsets() {
        return this.actinium$offsets;
    }

    @Override
    public int[] actinium$nextIndices() {
        return this.actinium$nextIndices;
    }

    @Override
    public VertexWriter[] actinium$writers() {
        return this.actinium$writers;
    }
}

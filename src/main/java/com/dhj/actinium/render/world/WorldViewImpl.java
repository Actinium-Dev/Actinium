package com.dhj.actinium.render.world;

import net.coderbot.iris.rendertarget.ShaderFrame;
import net.coderbot.iris.rendertarget.WorldView;
import net.minecraft.client.shader.Framebuffer;
import org.joml.Matrix4f;

public final class WorldViewImpl implements WorldView {
    @Override
    public boolean temporalActive() {
        return WorldRenderFrames.acceptsShaderInputs();
    }

    @Override
    public int processShaderFrame(ShaderFrame frame) {
        return WorldRenderFrames.processShaderFrame(frame);
    }

    @Override
    public Framebuffer framebuffer() {
        return WorldRenderFrames.target();
    }

    @Override
    public void applyHandJitter() {
        WorldFrameHistory.applyHandJitter();
    }

    @Override
    public Matrix4f stableProjection(Matrix4f actual) {
        return WorldFrameHistory.stableProjection(actual);
    }
}

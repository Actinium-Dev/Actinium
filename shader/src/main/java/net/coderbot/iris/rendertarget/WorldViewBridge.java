package net.coderbot.iris.rendertarget;

import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;
import org.joml.Matrix4f;

import java.util.function.Supplier;

/** Queries the host view, using the native framebuffer until the host registers. */
public final class WorldViewBridge {
    private static final Supplier<Framebuffer> NATIVE_TARGET = () -> Minecraft.getMinecraft().getFramebuffer();
    private static volatile WorldView view;

    private WorldViewBridge() {
    }

    public static WorldView setView(WorldView newView) {
        WorldView previous = view;
        view = newView;
        return previous;
    }

    public static Framebuffer framebuffer() {
        return framebuffer(NATIVE_TARGET);
    }

    static Framebuffer framebuffer(Supplier<Framebuffer> nativeTarget) {
        WorldView current = view;
        return current != null ? current.framebuffer() : nativeTarget.get();
    }

    public static void applyHandJitter() {
        WorldView current = view;
        if (current != null) {
            current.applyHandJitter();
        }
    }

    public static Matrix4f stableProjection(Matrix4f actual) {
        WorldView current = view;
        return current != null ? current.stableProjection(actual) : actual;
    }

    /** Returns whether the host is processing this view. */
    public static boolean temporalActive() {
        WorldView current = view;
        return current != null && current.temporalActive();
    }

    /** Offers the active side of the pack's color buffers to the host before or after final processing. */
    public static int processShaderFrame(ShaderFrame frame) {
        WorldView current = view;
        return current == null ? 0 : current.processShaderFrame(frame);
    }
}

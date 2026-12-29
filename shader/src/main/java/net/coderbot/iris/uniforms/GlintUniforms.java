package net.coderbot.iris.uniforms;

import net.coderbot.iris.gl.sampler.SamplerHolder;
import net.coderbot.iris.gl.uniform.FloatSupplier;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import org.joml.Vector4f;
import org.joml.Vector4fc;

import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Shares the host's glint texture, animation clock and intensity with shader programs. */
public final class GlintUniforms {
    private static final Vector4fc DISABLED = new Vector4f();
    private static IntSupplier texture;
    private static Supplier<Vector4fc> transform;
    private static FloatSupplier strength = () -> 1.0f;

    private GlintUniforms() {}

    public static void install(IntSupplier textureId, Supplier<Vector4fc> animation, FloatSupplier alpha) {
        texture = textureId;
        transform = animation;
        strength = alpha;
    }

    static void addStrength(UniformHolder uniforms) {
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "glintAlpha", strength);
    }

    public static void addTransform(UniformHolder uniforms, boolean shadow) {
        uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "iris_GlintTransform", shadow ? () -> DISABLED : transform);
    }

    public static void addSampler(SamplerHolder samplers, boolean shadow, IntSupplier white) {
        samplers.addDynamicSampler(() -> {
            int id = shadow ? 0 : texture.getAsInt();
            return id == 0 ? white.getAsInt() : id;
        }, "glintTexture");
    }
}

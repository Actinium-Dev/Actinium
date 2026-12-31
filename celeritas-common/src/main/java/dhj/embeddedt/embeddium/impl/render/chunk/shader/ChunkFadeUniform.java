package dhj.embeddedt.embeddium.impl.render.chunk.shader;

import com.mitchej123.lwjgl.MemoryStack;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderBindingContext;
import dhj.embeddedt.embeddium.impl.gl.shader.uniform.GlUniformFloat4v;

import java.nio.FloatBuffer;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/** Uploads the region's normalized section fade progress to one terrain program. */
public final class ChunkFadeUniform {
    private final GlUniformFloat4v uniform;
    // All fully faded regions can reuse the same uniform data in this program.
    private boolean uploadedFullyFaded;

    public ChunkFadeUniform(ShaderBindingContext context, String name) {
        this.uniform = context.bindUniformIfPresent(name, GlUniformFloat4v::new);
    }

    /** Compute replays have a linked program location without a terrain shader binding context. */
    public ChunkFadeUniform(int location) {
        this.uniform = location < 0 ? null : new GlUniformFloat4v(location);
    }

    public void set(long timestamp, long[] loadTimes, long newestLoadTime, long durationNanos) {
        if (uniform == null) {
            return;
        }

        boolean fullyFaded = durationNanos <= 0 || newestLoadTime == 0 || timestamp - newestLoadTime >= durationNanos;
        if (fullyFaded && this.uploadedFullyFaded) {
            return;
        }

        try (MemoryStack stack = LWJGL.stackPush()) {
            FloatBuffer buf = stack.mallocFloat(loadTimes.length);
            long ptr = LWJGL.memAddress(buf);
            if (fullyFaded) {
                for (int i = 0; i < loadTimes.length; i++) {
                    LWJGL.memPutFloat(ptr + (long) i * Float.BYTES, 1.0f);
                }
            } else {
                float invDuration = 1.0f / durationNanos;
                for (int i = 0; i < loadTimes.length; i++) {
                    long loadTime = loadTimes[i];
                    float progress = loadTime == 0 ? 1.0f
                            : Math.max(0.0f, Math.min(1.0f, (timestamp - loadTime) * invDuration));
                    LWJGL.memPutFloat(ptr + (long) i * Float.BYTES, progress);
                }
            }
            uniform.setArray(buf);
        }
        this.uploadedFullyFaded = fullyFaded;
    }
}

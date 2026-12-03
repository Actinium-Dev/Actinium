package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** Compiles the canonical transform kernel through the selected backend's shader compiler. */
public final class SoftwareVertexTransformProgram {
    private static final String SOURCE = resource("software_vertices.comp").replace(
        "#include \"software_normal_math.glsl\"", resource("software_normal_math.glsl"));
    private SoftwareVertexTransformProgram() {}

    public static int compile(RenderBackend backend) {
        final int shader = backend.createShader(GL43.GL_COMPUTE_SHADER);
        final int program = backend.createProgram();
        try {
            backend.shaderSource(shader, source());
            backend.compileShader(shader);
            if (backend.getShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
                throw failure("Software vertex shader compilation failed", backend.getShaderInfoLog(shader));
            }
            backend.attachShader(program, shader);
            backend.linkProgram(program);
            if (backend.getProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw failure("Software vertex program link failed", backend.getProgramInfoLog(program));
            }
            return program;
        } catch (RuntimeException | Error failure) {
            backend.deleteProgram(program);
            throw failure;
        } finally {
            backend.deleteShader(shader);
        }
    }

    /** Returns the production shader source for native compile and output comparisons. */
    public static String source() {
        return SOURCE;
    }

    private static String resource(String name) {
        final String path = "/assets/actinium/shaders/instances/" + name;
        try (InputStream stream = SoftwareVertexTransformProgram.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("Missing software vertex shader: " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read software vertex shader", failure);
        }
    }

    private static IllegalStateException failure(String message, String details) {
        GLStateManager.LOGGER.error("{}: {}", message, details);
        return new IllegalStateException(message + ": " + details);
    }
}

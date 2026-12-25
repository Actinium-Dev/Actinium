package com.dhj.actinium.render.world;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Owns a desktop GL program for the world and presentation passes. */
final class WorldRenderProgram implements AutoCloseable {
    private int program;

    private WorldRenderProgram(int program) {
        this.program = program;
        DepthColorStorage.registerOwnedProgram(program);
    }

    /** Uses one triangle with no vertex attributes. Fragments address the target via gl_FragCoord. */
    static WorldRenderProgram fullscreen(String fragment, String... outputs) {
        return link("actinium:fullscreen.vert", fragment, outputs);
    }

    static WorldRenderProgram link(String vertex, String fragment, String... outputs) {
        return build(ShaderLoader.getShaderSource(vertex), ShaderLoader.getShaderSource(fragment),
                vertex, fragment, outputs);
    }

    static WorldRenderProgram compile(String vertexSource, String fragmentSource, String... outputs) {
        return build(vertexSource, fragmentSource, "world vertex shader", "world fragment shader", outputs);
    }

    private static WorldRenderProgram build(String vertexSource, String fragmentSource, String vertex,
                                            String fragment, String[] outputs) {
        int program = GLSMPrograms.glCreateProgram();
        try {
            int vs = attach(program, GL20.GL_VERTEX_SHADER, vertexSource, vertex);
            int fs = attach(program, GL20.GL_FRAGMENT_SHADER, fragmentSource, fragment);
            for (int i = 0; i < outputs.length; i++) {
                GLSMPrograms.glBindFragDataLocation(program, i, outputs[i]);
            }
            GLSMPrograms.glLinkProgram(program);
            if (GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
                throw new IllegalStateException("Failed to link " + vertex + " and " + fragment + ": "
                        + GLSMPrograms.glGetProgramInfoLog(program));
            }
            GLSMPrograms.glDetachShader(program, vs);
            GLSMPrograms.glDetachShader(program, fs);
            return new WorldRenderProgram(program);
        } catch (RuntimeException | Error failure) {
            GLSMPrograms.glDeleteProgram(program);
            throw failure;
        }
    }

    private static int attach(int program, int type, String source, String name) {
        int shader = GLSMPrograms.glCreateShader(type);
        try {
            // The legacy shader loader rewrites GLSL 1.30 to 1.20 on GL 3.0 and 3.1.
            RENDER_BACKEND.shaderSource(shader, source);
            GLSMPrograms.glCompileShader(shader);
            if (GLSMPrograms.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) {
                throw new IllegalStateException("Failed to compile " + name + ": " + GLSMPrograms.glGetShaderInfoLog(shader));
            }
            GLSMPrograms.glAttachShader(program, shader);
            return shader;
        } finally {
            // Attached shaders live until detached or the program is deleted.
            GLSMPrograms.glDeleteShader(shader);
        }
    }

    int handle() {
        if (program == 0) throw new IllegalStateException("World render program has been closed");
        return program;
    }

    void bind() {
        GLSMPrograms.glUseProgram(handle());
    }

    int uniform(String name) {
        int location = GLSMPrograms.glGetUniformLocation(handle(), name);
        if (location < 0) throw new IllegalStateException("Missing active uniform " + name + " in program " + program);
        return location;
    }

    /** Removes the Iris registration without deleting a name that belonged to a lost context. */
    void abandon() {
        if (program == 0) return;
        DepthColorStorage.unregisterOwnedProgram(program);
        program = 0;
    }

    @Override
    public void close() {
        int owned = program;
        abandon();
        if (owned != 0) GLSMPrograms.glDeleteProgram(owned);
    }
}

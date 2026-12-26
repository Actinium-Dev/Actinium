package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.angelica.glsm.shader.UniformDefaults;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.LOGGER;

/** GLES forbids uniform initializers, so each link must restore the compiled stages' values. */
final class GlesUniformDefaults {
    private static final class Shader {
        Map<String, int[]> source = Map.of();
        Map<String, int[]> compiled = Map.of();
    }

    private final Int2ObjectOpenHashMap<Shader> shaders = new Int2ObjectOpenHashMap<>();
    private final Set<Integer> pendingPrograms = ConcurrentHashMap.newKeySet();

    synchronized void sourced(int shader, Map<String, int[]> defaults) {
        UniformDefaults.warnNotEvaluated(LOGGER, shader, defaults);
        Shader state = shaders.get(shader);
        if (state == null) {
            if (defaults.isEmpty()) return;
            state = new Shader();
            shaders.put(shader, state);
        }
        state.source = defaults;
    }

    synchronized void compiled(int shader) {
        final Shader state = shaders.get(shader);
        if (state == null) return;
        if (state.source.isEmpty()) shaders.remove(shader);
        else state.compiled = state.source;
    }

    synchronized void forgetIfDeleted(int shader) {
        if (shaders.containsKey(shader) && !GL20C.glIsShader(shader)) shaders.remove(shader);
    }

    synchronized void programDeleted(int program) {
        if (shaders.isEmpty()) return;
        if (GL20C.glIsProgram(program)) pendingPrograms.add(program);
        else forgetDeletedShaders();
    }

    void programBound() {
        // Deleting the current program releases its shader references only after the next bind.
        if (!pendingPrograms.isEmpty() && pendingPrograms.removeIf(program -> !GL20C.glIsProgram(program))) {
            forgetDeletedShaders();
        }
    }

    private synchronized void forgetDeletedShaders() {
        for (var it = shaders.keySet().iterator(); it.hasNext(); ) {
            if (!GL20C.glIsShader(it.nextInt())) it.remove();
        }
    }

    void link(int program) {
        final Map<String, int[]> defaults = new HashMap<>();
        synchronized (this) {
            if (!shaders.isEmpty()) {
                final int[] attached = new int[GL20C.glGetProgrami(program, GL20C.GL_ATTACHED_SHADERS)];
                if (attached.length > 0) GL20C.glGetAttachedShaders(program, null, attached);
                for (int shader : attached) {
                    final Shader state = shaders.get(shader);
                    if (state == null) continue;
                    final String conflict = UniformDefaults.mergeOrConflict(defaults, state.compiled);
                    if (conflict != null) {
                        LOGGER.error("Program {}: {}", program, conflict);
                        rejectLink(program, attached);
                        return;
                    }
                }
            }
        }
        GL20C.glLinkProgram(program);
        if (!defaults.isEmpty() && GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == GL11C.GL_TRUE) {
            write(program, defaults);
        }
    }

    private static void rejectLink(int program, int[] attached) {
        // Keep delete-pending shaders alive while forcing the driver to report a failed link.
        final int keeper = GL20C.glCreateProgram();
        try {
            for (int shader : attached) {
                GL20C.glAttachShader(keeper, shader);
                GL20C.glDetachShader(program, shader);
            }
            GL20C.glLinkProgram(program);
        } finally {
            for (int shader : attached) GL20C.glAttachShader(program, shader);
            GL20C.glDeleteProgram(keeper);
        }
    }

    private void write(int program, Map<String, int[]> defaults) {
        final int count = GL20C.glGetProgrami(program, GL20C.GL_ACTIVE_UNIFORMS);
        final int length = GL20C.glGetProgrami(program, GL20C.GL_ACTIVE_UNIFORM_MAX_LENGTH);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final var size = stack.mallocInt(1);
            final var type = stack.mallocInt(1);
            for (int i = 0; i < count; i++) {
                final String name = GL20C.glGetActiveUniform(program, i, length, size, type);
                final String base = name.endsWith("[0]") ? name.substring(0, name.length() - 3) : name;
                final int[] words = defaults.get(base);
                if (words == null) continue;
                final int location = GL20C.glGetUniformLocation(program, name);
                if (location < 0) continue;
                final Setter setter = setters.get(type.get(0));
                if (setter == null) throw new IllegalArgumentException("Unsupported GLES uniform type for " + name + ": " + type.get(0));
                setter.write(program, location, size.get(0), words);
            }
        }
    }

    // Program uniforms leave the current executable bound, even if it is pending deletion.
    private record Setter(long function, int components, boolean matrix) {
        void write(int program, int location, int size, int[] words) {
            final int count = Math.min(size, words.length / components);
            if (matrix) {
                final float[] values = new float[count * components];
                for (int i = 0; i < values.length; i++) values[i] = Float.intBitsToFloat(words[i]);
                JNI.callPV(program, location, count, false, values, function);
            } else {
                JNI.callPV(program, location, count, words, function);
            }
        }
    }

    private final Int2ObjectOpenHashMap<Setter> setters = new Int2ObjectOpenHashMap<>();

    GlesUniformDefaults() {
        vector(GL11C.GL_FLOAT, 1, "fv");
        vector(GL20C.GL_FLOAT_VEC2, 2, "fv");
        vector(GL20C.GL_FLOAT_VEC3, 3, "fv");
        vector(GL20C.GL_FLOAT_VEC4, 4, "fv");
        vector(GL11C.GL_INT, 1, "iv");
        vector(GL20C.GL_INT_VEC2, 2, "iv");
        vector(GL20C.GL_INT_VEC3, 3, "iv");
        vector(GL20C.GL_INT_VEC4, 4, "iv");
        setters.put(GL20C.GL_BOOL, setters.get(GL11C.GL_INT));
        setters.put(GL20C.GL_BOOL_VEC2, setters.get(GL20C.GL_INT_VEC2));
        setters.put(GL20C.GL_BOOL_VEC3, setters.get(GL20C.GL_INT_VEC3));
        setters.put(GL20C.GL_BOOL_VEC4, setters.get(GL20C.GL_INT_VEC4));
        vector(GL11C.GL_UNSIGNED_INT, 1, "uiv");
        vector(GL30C.GL_UNSIGNED_INT_VEC2, 2, "uiv");
        vector(GL30C.GL_UNSIGNED_INT_VEC3, 3, "uiv");
        vector(GL30C.GL_UNSIGNED_INT_VEC4, 4, "uiv");
        matrix(GL20C.GL_FLOAT_MAT2, 2, 2);
        matrix(GL20C.GL_FLOAT_MAT3, 3, 3);
        matrix(GL20C.GL_FLOAT_MAT4, 4, 4);
        matrix(GL21C.GL_FLOAT_MAT2x3, 2, 3);
        matrix(GL21C.GL_FLOAT_MAT2x4, 2, 4);
        matrix(GL21C.GL_FLOAT_MAT3x2, 3, 2);
        matrix(GL21C.GL_FLOAT_MAT3x4, 3, 4);
        matrix(GL21C.GL_FLOAT_MAT4x2, 4, 2);
        matrix(GL21C.GL_FLOAT_MAT4x3, 4, 3);
    }

    private void vector(int type, int width, String suffix) {
        setters.put(type, new Setter(GlesFunctions.require("glProgramUniform" + width + suffix), width, false));
    }

    private void matrix(int type, int columns, int rows) {
        final String shape = columns == rows ? Integer.toString(columns) : columns + "x" + rows;
        setters.put(type, new Setter(GlesFunctions.require("glProgramUniformMatrix" + shape + "fv"), columns * rows, true));
    }
}

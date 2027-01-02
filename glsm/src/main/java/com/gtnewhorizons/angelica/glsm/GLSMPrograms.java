package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack;
import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureChanges;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandType;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.glsm.shader.SpirvShaderTranslator;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.IntegerStateStack;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ARBShaderObjects;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.KHRDebug;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.BYPASS_CACHE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.TEXTURE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.TEXTURE_RENAMED;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.decodeShaderSourceString;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.generateVertexShaderIfNeeded;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.initConfig;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isFragmentShader;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isTextureBuffer;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.programLifetimeGeneration;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordGpuCommand;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMPrograms {

    // glShaderSource replaces the queryable text before it replaces the compiled fragment inputs.
    private static final ConcurrentHashMap<Integer, String> compiledPassthroughVertices = new ConcurrentHashMap<>();
    private record ShaderNames(int uploaded, int compiled) {}
    private static final ConcurrentHashMap<Integer, ShaderNames> shaderNames = new ConcurrentHashMap<>();

    private GLSMPrograms() {}

    /** Selects the instancing layout that the next FFP program selection compiles for. */
    public static void setFfpInstancing(Instancing mode) {
        if (ctx().ffpInstancing != mode) ctx().invalidateModelDrawInputs();
        ctx().ffpInstancing = mode;
    }

    /** The caller owns the topology. Foreign tessellation programs keep their explicit patch size. */
    public static void registerTrianglePatchProgram(int program) {
        if (program == 0) throw new IllegalArgumentException("A linked patch program is required");
        GLContextState context = ctx();
        context.trianglePatchPrograms.add(program);
        if (context.effectiveProgram == program && !context.effectiveProgramFfp) {
            context.effectiveProgramPatches = true;
        }
    }

    private static void discardPatchTopology(int program) {
        GLContextState context = ctx();
        if (context.trianglePatchPrograms.remove(program) && context.effectiveProgram == program) {
            context.effectiveProgramPatches = false;
        }
    }

    public static void glUseProgram(int program) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordUseProgram(program);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }

        final boolean caching = isCachingEnabled();
        final GLContextState context = ctx();
        final int prev = context.activeProgram;
        final boolean changed = program != prev || context.programRelinked;
        final boolean bind = BYPASS_CACHE || !caching || changed;
        if (program != 0 && bind) {
            final int error = RENDER_BACKEND.programUseError(program);
            if (error != GL11.GL_NO_ERROR) {
                GLStateManager.recordError(error);
                return;
            }
        }
        final ShaderManager ffp = ShaderManager.getInstance();
        if (program == 0 && ffp.isEnabled()) {
            if (caching && prev == 0 && ffp.isActive()) {
                return;
            }
            if (prev != 0 || !ffp.isActive()) ctx().invalidateModelDrawInputs();
            if (caching) {
                if (prev != 0) ctx().programGeneration++;
                ctx().activeProgram = 0;
                CompatUniformManager.onBindProgram(0);
            }
            if (GLSMHooks.hasActiveConsumers() && GLSMHooks.PROGRAM_CHANGE.hasListeners()) {
                GLSMHooks.programChangeEvent.previousProgram = prev;
                GLSMHooks.programChangeEvent.newProgram = 0;
                GLSMHooks.programChangeEvent.postBind = false;
                GLSMHooks.PROGRAM_CHANGE.post(GLSMHooks.programChangeEvent);
            }
            recordGpuCommand(GpuCommandType.PROGRAM_USE, program, 0);
            ffp.activate();
            CaptureChanges.integer("requested_program", prev, 0);
            if (GLSMHooks.hasActiveConsumers() && GLSMHooks.PROGRAM_CHANGE.hasListeners()) {
                GLSMHooks.programChangeEvent.previousProgram = prev;
                GLSMHooks.programChangeEvent.newProgram = 0;
                GLSMHooks.programChangeEvent.postBind = true;
                GLSMHooks.PROGRAM_CHANGE.post(GLSMHooks.programChangeEvent);
            }
            return;
        }

        if (ffp.isActive()) {
            ctx().invalidateModelDrawInputs();
            ffp.deactivate();
        }

        if (bind) {
            if (changed) context.invalidateModelDrawInputs();
            if (caching) {
                context.programGeneration++;
                context.activeProgram = program;
            }
            if (GLSMHooks.hasActiveConsumers() && GLSMHooks.PROGRAM_CHANGE.hasListeners()) {
                GLSMHooks.programChangeEvent.previousProgram = prev;
                GLSMHooks.programChangeEvent.newProgram = program;
                GLSMHooks.programChangeEvent.postBind = false;
                GLSMHooks.PROGRAM_CHANGE.post(GLSMHooks.programChangeEvent);
            }
            if (initConfig != null && initConfig.isLwjglDebug()) {
                final String programName = GLDebug.getObjectLabel(KHRDebug.GL_PROGRAM, program);
                GLDebug.debugMessage("Activating Program - " + program + ":" + programName);
            }
            recordGpuCommand(GpuCommandType.PROGRAM_USE, program, 0);
            RENDER_BACKEND.useProgram(program);
            context.setEffectiveProgram(program);
            if (caching && changed) CompatUniformManager.onBindProgram(program);
            CaptureChanges.integer("program", prev, program);
            CompatUniformManager.onUseProgram(program);
            if (GLSMHooks.hasActiveConsumers() && GLSMHooks.PROGRAM_CHANGE.hasListeners()) {
                GLSMHooks.programChangeEvent.previousProgram = prev;
                GLSMHooks.programChangeEvent.newProgram = program;
                GLSMHooks.programChangeEvent.postBind = true;
                GLSMHooks.PROGRAM_CHANGE.post(GLSMHooks.programChangeEvent);
            }
        }
    }

    public static void glShaderSource(int shader, CharSequence source) {
        rejectExitCapture();
        if (RENDER_BACKEND.getShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_TRUE && isFragmentShader(shader)) {
            compiledPassthroughVertices.computeIfAbsent(shader,
                id -> CompatShaderTransformer.generatePassthroughVertexShader(glGetShaderSource(id)));
        }
        String original = source.toString();
        String src = original;
        if (!RenderSystem.isGLES() || !SpirvShaderTranslator.isGlslEs(src)) {
            src = GlslTransformUtils.prepareForUpload(src);
            if (ShaderManager.getInstance().isEnabled()) {
                src = CompatShaderTransformer.transformPrepared(src, isFragmentShader(shader));
            }
        }
        RENDER_BACKEND.shaderSource(shader, src);
        int names = GlslTransformUtils.uploadedUniformNames(original, src);
        ShaderNames previous = shaderNames.isEmpty() ? null : shaderNames.get(shader);
        if (names != 0 || previous != null) shaderNames.put(shader, new ShaderNames(names, previous == null ? 0 : previous.compiled));
    }

    static String passthroughVertexSource(int fragmentShader) {
        String compiled = compiledPassthroughVertices.get(fragmentShader);
        return compiled != null ? compiled : CompatShaderTransformer.generatePassthroughVertexShader(glGetShaderSource(fragmentShader));
    }

    private static void discardDeletedShader(int shader) {
        if ((!shaderNames.isEmpty() && shaderNames.containsKey(shader)) || compiledPassthroughVertices.containsKey(shader)) {
            if (RENDER_BACKEND.isShader(shader)) return;
            shaderNames.remove(shader);
            compiledPassthroughVertices.remove(shader);
        }
    }

    private static void discardDeletedShaders() {
        if (!compiledPassthroughVertices.isEmpty()) {
            compiledPassthroughVertices.keySet().removeIf(shader -> !RENDER_BACKEND.isShader(shader));
        }
        if (!shaderNames.isEmpty()) shaderNames.keySet().removeIf(shader -> !RENDER_BACKEND.isShader(shader));
    }

    private static int attachedUniformNames(int program) {
        if (shaderNames.isEmpty()) return 0;
        int count = RENDER_BACKEND.getProgrami(program, GL20.GL_ATTACHED_SHADERS);
        if (count == 0) return 0;
        try (var stack = MemoryStack.stackPush()) {
            var shaders = stack.mallocInt(count);
            RENDER_BACKEND.getAttachedShaders(program, null, shaders);
            int names = 0;
            for (int i = 0; i < count; i++) {
                ShaderNames stage = shaderNames.get(shaders.get(i));
                if (stage != null) names |= stage.compiled;
            }
            return names;
        }
    }

    public static void glShaderSource(int shader, ByteBuffer source) {
        final byte[] bytes = new byte[source.remaining()];
        final int pos = source.position();
        source.get(bytes);
        source.position(pos);
        glShaderSource(shader, new String(bytes, StandardCharsets.UTF_8));
    }

    public static void glShaderSource(int shader, CharSequence[] sources) {
        int totalLen = 0;
        for (CharSequence s : sources) totalLen += s.length();
        final StringBuilder sb = new StringBuilder(totalLen);
        for (CharSequence s : sources) sb.append(s);
        glShaderSource(shader, sb.toString());
    }

    public static void glLinkProgram(int program) {
        finishLink(program, requestLink(program));
    }

    public static boolean useCompilerThreads(int count) {
        rejectExitCapture();
        return RENDER_BACKEND.useCompilerThreads(count);
    }

    /** Keep the attached stages alive until finishLink resolves the linked uniform aliases. */
    public static long requestLink(int program) {
        rejectExitCapture();
        if (ctx().activeProgram == program) ctx().invalidateModelDrawInputs();
        if (ProgramBinaryCache.isEnabled()) {
            ProgramBinaryCache.markRetrievable(program);
        }
        long linkEpoch = CompatUniformManager.beforeLinkProgram(program);
        int generatedVertex = ShaderManager.getInstance().isEnabled() ? generateVertexShaderIfNeeded(program) : 0;
        try {
            RENDER_BACKEND.linkProgram(program);
        } finally {
            if (generatedVertex != 0) RENDER_BACKEND.detachShader(program, generatedVertex);
        }
        return linkEpoch;
    }

    public static void finishLink(int program, long linkEpoch) {
        rejectExitCapture();
        if (ctx().trianglePatchPrograms.contains(program) && RENDER_BACKEND.getProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_TRUE) {
            discardPatchTopology(program);
        }
        CaptureResources.programLinked(program, "link_program");
        ProvokingVertexEmulation.onProgramLinked();
        CompatUniformManager.onLinkProgram(program, linkEpoch, attachedUniformNames(program));
    }

    public static void glDeleteProgram(int program) {
        rejectExitCapture();
        if (program == 0) return;
        CompatUniformManager.onDeleteProgram(program);

        // GL defers deletion of a bound program until unbind; the program cache entry stays set so the
        // cache matches GL_CURRENT_PROGRAM and the next glUseProgram is not skipped as redundant.
        if (GLSMHooks.PROGRAM_DELETE.hasListeners()) {
            GLSMHooks.programDeleteEvent.program = program;
            GLSMHooks.PROGRAM_DELETE.post(GLSMHooks.programDeleteEvent);
        }
        RENDER_BACKEND.deleteProgram(program);
        ctx().trianglePatchPrograms.remove(program);
        discardDeletedShaders();
        CaptureResources.deleted("program", program);
        programLifetimeGeneration++;
    }

    public static int glCreateShader(int type) {
        int shader = RENDER_BACKEND.createShader(type);
        // The last unbind of a deleted program can free an attached shader name.
        compiledPassthroughVertices.remove(shader);
        if (!shaderNames.isEmpty()) shaderNames.remove(shader);
        return shader;
    }

    public static void glCompileShader(int shader) {
        rejectExitCapture();
        RENDER_BACKEND.compileShader(shader);
        ShaderNames names = shaderNames.isEmpty() ? null : shaderNames.get(shader);
        if ((names != null || compiledPassthroughVertices.containsKey(shader))
            && RENDER_BACKEND.getShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_TRUE) {
            compiledPassthroughVertices.remove(shader);
            if (names != null) {
                if (names.uploaded == 0) shaderNames.remove(shader);
                else shaderNames.put(shader, new ShaderNames(names.uploaded, names.uploaded));
            }
        }
    }

    public static int glCreateProgram() {
        final int program = RENDER_BACKEND.createProgram();
        CaptureResources.created("program", program);
        programLifetimeGeneration++;
        return program;
    }

    public static void glAttachShader(int program, int shader) {
        rejectExitCapture();
        RENDER_BACKEND.attachShader(program, shader);
    }

    public static void glDeleteShader(int shader) {
        rejectExitCapture();
        RENDER_BACKEND.deleteShader(shader);
        discardDeletedShader(shader);
    }

    public static void glBindAttribLocation(int program, int index, CharSequence name) {
        rejectExitCapture();
        RENDER_BACKEND.bindAttribLocation(program, index, name);
    }

    public static int glGetShaderi(int shader, int pname) {
        rejectExitCapture();
        return RENDER_BACKEND.getShaderi(shader, pname);
    }

    public static String glGetShaderInfoLog(int shader, int maxLength) {
        rejectExitCapture();
        return RENDER_BACKEND.getShaderInfoLog(shader, maxLength);
    }

    public static String glGetShaderInfoLog(int shader) {
        rejectExitCapture();
        return RENDER_BACKEND.getShaderInfoLog(shader);
    }

    public static void glGetShaderInfoLog(int shader, IntBuffer length, ByteBuffer infoLog) {
        rejectExitCapture();
        RENDER_BACKEND.getShaderInfoLog(shader, length, infoLog);
    }

    public static void glGetShaderInfoLog(int shader, int[] length, ByteBuffer infoLog) {
        rejectExitCapture();
        RENDER_BACKEND.getShaderInfoLog(shader, length, infoLog);
    }

    public static int glGetProgrami(int program, int pname) {
        rejectExitCapture();
        return RENDER_BACKEND.getProgrami(program, pname);
    }

    public static String glGetProgramInfoLog(int program, int maxLength) {
        rejectExitCapture();
        return RENDER_BACKEND.getProgramInfoLog(program, maxLength);
    }

    public static String glGetProgramInfoLog(int program) {
        rejectExitCapture();
        return RENDER_BACKEND.getProgramInfoLog(program);
    }

    public static void glGetProgramInfoLog(int program, IntBuffer length, ByteBuffer infoLog) {
        rejectExitCapture();
        RENDER_BACKEND.getProgramInfoLog(program, length, infoLog);
    }

    public static void glGetProgramInfoLog(int program, int[] length, ByteBuffer infoLog) {
        rejectExitCapture();
        RENDER_BACKEND.getProgramInfoLog(program, length, infoLog);
    }

    public static int glGetUniformLocation(int program, CharSequence name) {
        int loc = uniformLocation(program, name);
        return loc == -1 && TEXTURE.contentEquals(name) ? RENDER_BACKEND.getUniformLocation(program, TEXTURE_RENAMED) : loc;
    }

    // Iris handles the texture/gtexture pair itself, including packs that declare both samplers.
    static int uniformLocation(int program, CharSequence name) {
        rejectExitCapture();
        return RENDER_BACKEND.getUniformLocation(program, renamedUniform(program, name.toString()));
    }

    public static String renamedUniform(int program, String name) {
        if (!name.startsWith("sample") && !name.startsWith("new") && name.indexOf('.') < 0
            && !GlslTransformUtils.usesLinkPrefix(name)) return name;
        return GlslTransformUtils.renamedUniform(name, CompatUniformManager.uniformAliases(program));
    }

    public static int glGetUniformLocation(int program, ByteBuffer name) {
        rejectExitCapture();
        if (!name.isDirect() || CompatUniformManager.uniformAliases(program) != 0) {
            return glGetUniformLocation(program, RenderBackend.shaderName(name));
        }
        int loc = RENDER_BACKEND.getUniformLocation(program, name);
        if (loc == -1 && isTextureBuffer(name)) {
            loc = RENDER_BACKEND.getUniformLocation(program, TEXTURE_RENAMED);
        }
        return loc;
    }

    public static int glGetAttribLocation(int program, CharSequence name) {
        rejectExitCapture();
        int loc = RENDER_BACKEND.getAttribLocation(program, name);
        if (loc == -1 && TEXTURE.contentEquals(name)) {
            loc = RENDER_BACKEND.getAttribLocation(program, TEXTURE_RENAMED);
        }
        return loc;
    }

    public static int glGetAttribLocation(int program, ByteBuffer name) {
        rejectExitCapture();
        int loc = RENDER_BACKEND.getAttribLocation(program, name);
        if (loc == -1 && isTextureBuffer(name)) {
            loc = RENDER_BACKEND.getAttribLocation(program, TEXTURE_RENAMED);
        }
        return loc;
    }

    public static void glUniform1f(int location, float v0) {
        rejectExitCapture();
        RENDER_BACKEND.uniform1f(location, v0);
    }

    public static void glUniform2f(int location, float v0, float v1) {
        rejectExitCapture();
        RENDER_BACKEND.uniform2f(location, v0, v1);
    }

    public static void glUniform3f(int location, float v0, float v1, float v2) {
        rejectExitCapture();
        RENDER_BACKEND.uniform3f(location, v0, v1, v2);
    }

    public static void glUniform4f(int location, float v0, float v1, float v2, float v3) {
        rejectExitCapture();
        RENDER_BACKEND.uniform4f(location, v0, v1, v2, v3);
    }

    public static void glUniform1i(int location, int v0) {
        rejectExitCapture();
        RENDER_BACKEND.uniform1i(location, v0);
    }

    public static void glUniform2i(int location, int v0, int v1) {
        rejectExitCapture();
        RENDER_BACKEND.uniform2i(location, v0, v1);
    }

    public static void glUniform3i(int location, int v0, int v1, int v2) {
        rejectExitCapture();
        RENDER_BACKEND.uniform3i(location, v0, v1, v2);
    }

    public static void glUniformMatrix3(int location, boolean transpose, FloatBuffer matrices) {
        rejectExitCapture();
        RENDER_BACKEND.uniformMatrix3(location, transpose, matrices);
    }

    public static void glUniformMatrix4(int location, boolean transpose, FloatBuffer matrices) {
        rejectExitCapture();
        RENDER_BACKEND.uniformMatrix4(location, transpose, matrices);
    }

    public static void glUniformMatrix3(int location, boolean transpose, float[] matrices) {
        RENDER_BACKEND.uniformMatrix3(location, transpose, matrices);
    }

    public static void glUniformMatrix4(int location, boolean transpose, float[] matrices) {
        RENDER_BACKEND.uniformMatrix4(location, transpose, matrices);
    }

    public static void glGetActiveUniform(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        rejectExitCapture();
        if (CompatUniformManager.uniformAliases(program) == 0) {
            RENDER_BACKEND.getActiveUniform(program, index, length, size, type, name);
        } else {
            writeDeclaredUniform(program, index, length, size, type, name);
        }
    }

    public static void glGetActiveUniform(int program, int index, int[] length, int[] size, int[] type, ByteBuffer name) {
        rejectExitCapture();
        if (CompatUniformManager.uniformAliases(program) == 0) {
            RENDER_BACKEND.getActiveUniform(program, index, length, size, type, name);
        } else {
            writeDeclaredUniform(program, index, length == null ? null : IntBuffer.wrap(length),
                size == null ? null : IntBuffer.wrap(size), type == null ? null : IntBuffer.wrap(type), name);
        }
    }

    private static void writeDeclaredUniform(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        try (var stack = MemoryStack.stackPush()) {
            var sizeType = stack.mallocInt(2);
            String declared = declaredUniform(program, index, name.remaining(), sizeType);
            if (length != null) length.put(length.position(), declared.length());
            if (size != null) size.put(size.position(), sizeType.get(0));
            if (type != null) type.put(type.position(), sizeType.get(1));
            if (name.hasRemaining()) name.duplicate().put(declared.getBytes(StandardCharsets.US_ASCII)).put((byte) 0);
        }
    }

    // Truncating the driver's longer name first can cut off the entire identifier.
    private static String declaredUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        int capacity = RENDER_BACKEND.getProgrami(program, GL20.GL_ACTIVE_UNIFORM_MAX_LENGTH);
        String name = RenderSystem.getActiveUniform(program, index, capacity, sizeType);
        return name.substring(0, Math.min(name.length(), Math.max(0, maxLength - 1)));
    }

    public static String glGetActiveUniform(int program, int index, int maxLength) {
        // HammerLib calls the LWJGL 2 overload without a size/type buffer.
        try (var stack = MemoryStack.stackPush()) {
            var sizeType = stack.mallocInt(2);
            return CompatUniformManager.uniformAliases(program) == 0
                ? RenderSystem.getActiveUniform(program, index, maxLength, sizeType)
                : declaredUniform(program, index, maxLength, sizeType);
        }
    }

    public static void nglShaderSource(int shader, int count, long strings, long lengths) {
        rejectExitCapture();
            if (count <= 0) return;
            final CharSequence source;
            if (count == 1) {
                source = decodeShaderSourceString(strings, lengths, 0);
            } else {
                final StringBuilder sb = new StringBuilder();
                for (int i = 0; i < count; i++) sb.append(decodeShaderSourceString(strings, lengths, i));
                source = sb.toString();
            }
            glShaderSource(shader, source);
        }

    public static void glSpecializeShader(int shader, CharSequence entryPoint, IntBuffer constantIndex, IntBuffer constantValue) {
        rejectExitCapture();
            RENDER_BACKEND.specializeShader(shader, entryPoint, constantIndex, constantValue);
        }

    public static void glDetachShader(int program, int shader) {
        rejectExitCapture();
        RENDER_BACKEND.detachShader(program, shader);
        discardDeletedShader(shader);
    }

    public static void glValidateProgram(int program) {
        rejectExitCapture();
            RENDER_BACKEND.validateProgram(program);
        }

    public static boolean glIsProgram(int obj) {
        rejectExitCapture();
            return RENDER_BACKEND.isProgram(obj);
        }

    public static boolean glIsShader(int obj) {
        rejectExitCapture();
            return RENDER_BACKEND.isShader(obj);
        }

    public static void glDeleteObjectARB(int obj) {
        if (glIsShader(obj)) {
            glDeleteShader(obj);
        } else {
            glDeleteProgram(obj);
        }
    }

    public static int glGetHandleARB(int pname) {
        rejectExitCapture();
            return pname == ARBShaderObjects.GL_PROGRAM_OBJECT_ARB ? GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM) : RENDER_BACKEND.getInteger(pname);
        }

    public static void glGetObjectParameterARB(int obj, int pname, IntBuffer params) {
        rejectExitCapture();
            final var backend = RENDER_BACKEND;
            if (backend.isShader(obj)) {
                params.put(params.position(), backend.getShaderi(obj, pname));
            } else {
                backend.getProgramiv(obj, pname, params);
            }
        }

    public static void glGetObjectParameterARB(int obj, int pname, FloatBuffer params) {
        rejectExitCapture();
            final var backend = RENDER_BACKEND;
            params.put(params.position(), (float) (backend.isShader(obj) ? backend.getShaderi(obj, pname) : backend.getProgrami(obj, pname)));
        }

    public static int glGetObjectParameteriARB(int obj, int pname) {
        rejectExitCapture();
            final var backend = RENDER_BACKEND;
            return backend.isShader(obj) ? backend.getShaderi(obj, pname) : backend.getProgrami(obj, pname);
        }

    public static String glGetInfoLogARB(int obj, int maxLength) {
        rejectExitCapture();
            final var backend = RENDER_BACKEND;
            return backend.isShader(obj) ? backend.getShaderInfoLog(obj, maxLength) : backend.getProgramInfoLog(obj, maxLength);
        }

    public static void glGetInfoLogARB(int obj, IntBuffer length, ByteBuffer infoLog) {
        rejectExitCapture();
            final var backend = RENDER_BACKEND;
            if (backend.isShader(obj)) {
                backend.getShaderInfoLog(obj, length, infoLog);
            } else {
                backend.getProgramInfoLog(obj, length, infoLog);
            }
        }

    public static void glUniform4i(int location, int v0, int v1, int v2, int v3) {
        rejectExitCapture();
            RENDER_BACKEND.uniform4i(location, v0, v1, v2, v3);
        }

    public static void glUniform1(int location, FloatBuffer values) {
        rejectExitCapture();
            RENDER_BACKEND.uniform1fv(location, values);
        }

    public static void glUniform1(int location, IntBuffer values) {
        rejectExitCapture();
            RENDER_BACKEND.uniform1iv(location, values);
        }

    public static void glUniform1(int location, float[] values) {
            RENDER_BACKEND.uniform1fv(location, values);
        }

    public static void glUniform2(int location, FloatBuffer values) {
        rejectExitCapture();
            RENDER_BACKEND.uniform2(location, values);
        }

    public static void glUniform2(int location, IntBuffer values) {
        rejectExitCapture();
            RENDER_BACKEND.uniform2iv(location, values);
        }

    public static void glUniform3(int location, FloatBuffer values) {
        rejectExitCapture();
            RENDER_BACKEND.uniform3(location, values);
        }

    public static void glUniform3(int location, IntBuffer values) {
        rejectExitCapture();
            RENDER_BACKEND.uniform3iv(location, values);
        }

    public static void glUniform3(int location, float[] values) {
        rejectExitCapture();
            RENDER_BACKEND.uniform3fv(location, values);
        }

    public static void glUniform4(int location, FloatBuffer values) {
        rejectExitCapture();
            RENDER_BACKEND.uniform4(location, values);
        }

    public static void glUniform4(int location, IntBuffer values) {
        rejectExitCapture();
            RENDER_BACKEND.uniform4iv(location, values);
        }

    public static void glUniform4(int location, float[] values) {
        rejectExitCapture();
            RENDER_BACKEND.uniform4fv(location, values);
        }

    public static void glUniformMatrix2(int location, boolean transpose, FloatBuffer matrices) {
        rejectExitCapture();
            RENDER_BACKEND.uniformMatrix2(location, transpose, matrices);
        }

    public static void glGetActiveAttrib(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        rejectExitCapture();
            RENDER_BACKEND.getActiveAttrib(program, index, length, size, type, name);
        }

    public static void glGetActiveAttrib(int program, int index, int[] length, int[] size, int[] type, ByteBuffer name) {
        rejectExitCapture();
            RENDER_BACKEND.getActiveAttrib(program, index, length, size, type, name);
        }

    public static String glGetActiveAttrib(int program, int index, int maxLength, IntBuffer sizeType) {
        rejectExitCapture();
            return RENDER_BACKEND.getActiveAttrib(program, index, maxLength, sizeType);
        }

    public static String glGetActiveAttrib(int program, int index, int maxLength, IntBuffer size, IntBuffer type) {
            final IntBuffer sizeType = BufferUtils.createIntBuffer(2);
            final String name = RENDER_BACKEND.getActiveAttrib(program, index, maxLength, sizeType);
            if (size != null) size.put(size.position(), sizeType.get(0));
            if (type != null) type.put(type.position(), sizeType.get(1));
            return name;
        }

    public static String glGetActiveAttrib(int program, int index, IntBuffer size, IntBuffer type) {
            return glGetActiveAttrib(program, index, glGetProgrami(program, GL20.GL_ACTIVE_ATTRIBUTE_MAX_LENGTH), size, type);
        }

    public static void glGetAttachedShaders(int program, IntBuffer count, IntBuffer shaders) {
        rejectExitCapture();
            RENDER_BACKEND.getAttachedShaders(program, count, shaders);
        }

    public static void glGetAttachedShaders(int program, int[] count, int[] shaders) {
            RENDER_BACKEND.getAttachedShaders(program, count, shaders);
        }

    public static String glGetShaderSource(int shader, int maxLength) {
        rejectExitCapture();
            return RENDER_BACKEND.getShaderSource(shader, maxLength);
        }

    public static String glGetShaderSource(int shader) {
            return glGetShaderSource(shader, glGetShaderi(shader, GL20.GL_SHADER_SOURCE_LENGTH));
        }

    public static void glGetShaderSource(int shader, IntBuffer length, ByteBuffer source) {
        rejectExitCapture();
            RENDER_BACKEND.getShaderSource(shader, length, source);
        }

    public static void glGetShaderSource(int shader, int[] length, ByteBuffer source) {
        rejectExitCapture();
            RENDER_BACKEND.getShaderSource(shader, length, source);
        }

    public static void glGetUniform(int program, int location, FloatBuffer params) {
        rejectExitCapture();
            RENDER_BACKEND.getUniformfv(program, location, params);
        }

    public static void glGetUniform(int program, int location, IntBuffer params) {
        rejectExitCapture();
            RENDER_BACKEND.getUniformiv(program, location, params);
        }

    public static int getProgramGeneration() {
            return ctx().programGeneration;
        }

    public static IntegerStateStack getProgramStack() {
            return ctx().programStack;
        }

    public static BooleanStateStack getVertexProgramTwoSideState() {
            return ctx().vertexProgramTwoSideState;
        }

    public static int getActiveProgram() {
            return ctx().activeProgram;
        }

    public static void glBindFragDataLocation(int program, int colorNumber, CharSequence name) { rejectExitCapture(); RENDER_BACKEND.bindFragDataLocation(program, colorNumber, name); }

    public static int glGetUniformBlockIndex(int program, CharSequence name) { rejectExitCapture(); return RENDER_BACKEND.getUniformBlockIndex(program, name); }

    public static void glUniformBlockBinding(int program, int blockIndex, int binding) { rejectExitCapture(); RENDER_BACKEND.uniformBlockBinding(program, blockIndex, binding); }

    public static void glProgramParameteri(int program, int pname, int value) {
        rejectExitCapture();
        RENDER_BACKEND.programParameteri(program, pname, value);
    }

    public static void glGetProgramBinary(int program, IntBuffer length, IntBuffer binaryFormat, ByteBuffer binary) {
        rejectExitCapture();
        RENDER_BACKEND.getProgramBinary(program, length, binaryFormat, binary);
    }

    public static void glProgramBinary(int program, int binaryFormat, ByteBuffer binary) {
        glProgramBinary(program, binaryFormat, binary, GlslTransformUtils.LIGHT_SOURCE);
    }

    public static void glProgramBinary(int program, int binaryFormat, ByteBuffer binary, int uniformNames) {
        rejectExitCapture();
        RENDER_BACKEND.programBinary(program, binaryFormat, binary);
        ProvokingVertexEmulation.onProgramLinked();
        CaptureResources.programLinked(program, "program_binary");
        if (RENDER_BACKEND.getProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_TRUE) {
            discardPatchTopology(program);
            CompatUniformManager.onLinkProgram(program, CompatUniformManager.beforeLinkProgram(program), uniformNames);
        }
    }

    public static void glDispatchCompute(int x, int y, int z) { rejectExitCapture(); RENDER_BACKEND.dispatchCompute(x, y, z); }
}

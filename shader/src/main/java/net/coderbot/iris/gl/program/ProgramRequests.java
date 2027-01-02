package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.coderbot.iris.StartupShaderProgress;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.shader.ShaderType;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL20;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;

/** Each pipeline owns its pending links until the corresponding pass consumes them. */
public final class ProgramRequests implements AutoCloseable {
    // AMD drivers can block the splash context while another context is compiling.
    private static final int SPLASH_BATCH = 6;
    private static final long SPLASH_PAUSE_NANOS = 17_000_000L;
    private static final GlShader[] NO_STAGES = {};

    private final Map<RetainedPrograms.Sources, ArrayDeque<Request>> pending = new Object2ObjectOpenHashMap<>();
    private final IntArrayList batch = new IntArrayList(SPLASH_BATCH);

    record Request(int program, @Nullable ProgramBinaryCache.Key key, @Nullable ProgramCreator.Link link, GlShader[] shaders) {
        int finish(String name) {
            if (link == null) return program;
            try {
                return ProgramCreator.finish(name, key, link, shaders);
            } finally {
                for (GlShader shader : shaders) shader.destroy();
            }
        }

        void discard() {
            try {
                GLSMPrograms.glDeleteProgram(program);
            } finally {
                for (GlShader shader : shaders) shader.destroy();
            }
        }
    }

    public int request(String name, String vertex, @Nullable String geometry, @Nullable String control,
                       @Nullable String evaluation, String fragment) {
        var sources = new RetainedPrograms.Sources(vertex, geometry, control, evaluation, fragment, null);
        Request request = start(name, sources, null);
        pending.computeIfAbsent(sources, key -> new ArrayDeque<>()).add(request);
        if (request.link() != null && StartupShaderProgress.isOpen()) {
            batch.add(request.program());
            if (batch.size() == SPLASH_BATCH) {
                for (int i = 0; i < batch.size(); i++) {
                    GLSMPrograms.glGetProgrami(batch.getInt(i), GL20.GL_LINK_STATUS);
                }
                batch.clear();
                LockSupport.parkNanos(SPLASH_PAUSE_NANOS);
            }
        }
        return request.program();
    }

    @Nullable
    Request take(RetainedPrograms.Sources sources) {
        var requests = pending.get(sources);
        if (requests == null) return null;
        Request request = requests.remove();
        if (requests.isEmpty()) pending.remove(sources);
        batch.rem(request.program());
        return request;
    }

    @Override
    public void close() {
        batch.clear();
        Throwable failure = null;
        for (var requests : pending.values()) {
            while (!requests.isEmpty()) {
                try {
                    requests.remove().discard();
                } catch (RuntimeException | Error e) {
                    if (failure == null) failure = e;
                    else if (failure != e) failure.addSuppressed(e);
                }
            }
        }
        pending.clear();
        if (failure instanceof Error error) throw error;
        if (failure instanceof RuntimeException exception) throw exception;
    }

    static Request start(String name, RetainedPrograms.Sources sources, @Nullable ProgramBuilder.VertexReplay replay) {
        var lookup = RetainedPrograms.lookup(name, sources, () -> cacheKey(sources));
        if (lookup.program() != 0) return new Request(lookup.program(), null, null, NO_STAGES);

        GlShader[] shaders = sources.vertex() == null && sources.compute() != null
            ? new GlShader[] {new GlShader(ShaderType.COMPUTE, ShaderType.COMPUTE.fileName(name), sources.compute())}
            : ProgramBuilder.compileShaders(name, sources.vertex(), sources.geometry(), sources.tessControl(),
                sources.tessEval(), sources.fragment(), GLSMPrograms::glShaderSource);
        try {
            var link = ProgramCreator.request(name, replay == null ? ProgramCreator::bindDefaultAttributes : replay::beforeLink, shaders);
            return new Request(link.program(), lookup.key(), link, shaders);
        } catch (RuntimeException | Error failure) {
            for (GlShader shader : shaders) shader.destroy();
            throw failure;
        }
    }

    @Nullable
    private static ProgramBinaryCache.Key cacheKey(RetainedPrograms.Sources sources) {
        var key = ProgramCreator.cacheKey();
        if (key == null) return null;
        if (sources.vertex() != null) key.stage(ShaderType.VERTEX.id, sources.vertex());
        if (sources.geometry() != null) key.stage(ShaderType.GEOMETRY.id, sources.geometry());
        if (sources.tessControl() != null) key.stage(ShaderType.TESSELATION_CONTROL.id, sources.tessControl());
        if (sources.tessEval() != null) key.stage(ShaderType.TESSELATION_EVAL.id, sources.tessEval());
        if (sources.fragment() != null) key.stage(ShaderType.FRAGMENT.id, sources.fragment());
        if (sources.compute() != null) key.stage(ShaderType.COMPUTE.id, sources.compute());
        return key;
    }
}

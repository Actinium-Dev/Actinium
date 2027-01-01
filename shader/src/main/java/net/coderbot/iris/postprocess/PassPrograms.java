package net.coderbot.iris.postprocess;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.gl.buffer.FragmentOutputBuffer;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.LinkedProgram;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.pipeline.PipelineConstruction;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.jetbrains.annotations.Nullable;

import java.util.function.Function;

/** A pass may fail between linking a program and adding the pass to its renderer. */
public final class PassPrograms {
    private final ObjectArrayList<LinkedProgram> programs = new ObjectArrayList<>();
    private final CustomUniforms uniforms;
    private FragmentOutputBuffer outputs;

    public PassPrograms(CustomUniforms uniforms) {
        this.uniforms = uniforms;
    }

    public <P extends LinkedProgram> P build(ProgramBuilder builder, Function<ProgramBuilder, P> build) {
        try (builder) {
            P program = own(build.apply(builder));
            uniforms.mapholderToPass(builder, program);
            return program;
        } catch (RuntimeException | Error failure) {
            PipelineConstruction.cleanup(failure, () -> uniforms.removePass(builder));
            throw failure;
        }
    }

    <P extends LinkedProgram> P own(P program) {
        programs.add(program);
        return program;
    }

    public FullscreenReplay replay(ComputeProgram program, String source) {
        int words = RwImageStoreExtractor.parseFragmentWords(source);
        if (words > 0 && outputs == null) outputs = new FragmentOutputBuffer();
        return new FullscreenReplay(program, RwImageStoreExtractor.parseSentinel(source), words,
            RwImageStoreExtractor.parseVertexWords(source), words > 0 ? outputs : null);
    }

    public void release(@Nullable Throwable failure) {
        if (outputs != null) PipelineConstruction.cleanup(failure, outputs::destroy);
        for (int i = programs.size() - 1; i >= 0; i--) {
            var program = programs.get(i);
            PipelineConstruction.cleanup(failure, () -> uniforms.removePass(program));
            if (failure == null) program.destroy();
            else PipelineConstruction.cleanup(failure, program::discard);
        }
        programs.clear();
    }
}

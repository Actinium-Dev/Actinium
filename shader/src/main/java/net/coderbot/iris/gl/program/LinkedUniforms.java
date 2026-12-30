package net.coderbot.iris.gl.program;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import org.lwjgl.opengl.GL20;

import java.util.List;
import java.util.function.IntPredicate;

/** Shared only while setting up one link. GL can reuse the same program id after deletion. */
public final class LinkedUniforms {
    /** Visits each active uniform without allocating entries for single-pass programs. */
    @FunctionalInterface
    public interface Visitor {
        /** Receives the full linked name, array length and GL type. */
        void accept(String name, int size, int type);
    }

    private record Entry(String name, int size, int type) {}

    private final int program;
    private Entry[] entries;

    public LinkedUniforms(int program) {
        this.program = program;
    }

    public int program() {
        return program;
    }

    public void inspect(Visitor visitor) {
        visit(visitor, true);
    }

    /** A world texture override can also supply unnamed bindings, including individual array elements. */
    public List<String> sampler2DNames() {
        return samplerNames(type -> type == GL20.GL_SAMPLER_2D);
    }

    /** The reported size expands the innermost array, including fields of a struct array. */
    public List<String> samplerNames(IntPredicate acceptsType) {
        List<String> names = new ObjectArrayList<>();
        inspect((name, size, type) -> {
            if (!acceptsType.test(type)) return;
            names.add(name);
            if (size == 1) return;
            int index = name.lastIndexOf("[0]");
            for (int element = 1; element < size; element++) {
                names.add(index < 0 ? name + "[" + element + "]"
                    : name.substring(0, index) + "[" + element + "]" + name.substring(index + 3));
            }
        });
        return names;
    }

    /** Validation is the final reader. Most programs need no earlier sampler or image inspection. */
    public void finish(Visitor visitor) {
        visit(visitor, false);
        entries = null;
    }

    private void visit(Visitor visitor, boolean retain) {
        if (entries != null) {
            if (GLSMPerfDebug.isEnabled()) {
                Iris.logger.info("[IrisLinkedUniforms] program={} avoidedActiveUniformQueries={}", program, entries.length);
            }
            for (var entry : entries) visitor.accept(entry.name, entry.size, entry.type);
            return;
        }

        int count = GLSMPrograms.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORMS);
        if (count == 0) return;
        int maxLength = GLSMPrograms.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORM_MAX_LENGTH);
        var cache = retain ? new Entry[count] : null;
        try (var stack = MemoryStack.stackPush()) {
            var sizeType = stack.mallocInt(2);
            for (int index = 0; index < count; index++) {
                String name = RenderSystem.getActiveUniform(program, index, maxLength, sizeType);
                int size = sizeType.get(0);
                int type = sizeType.get(1);
                if (retain) cache[index] = new Entry(name, size, type);
                visitor.accept(name, size, type);
            }
        }
        entries = cache;
    }
}

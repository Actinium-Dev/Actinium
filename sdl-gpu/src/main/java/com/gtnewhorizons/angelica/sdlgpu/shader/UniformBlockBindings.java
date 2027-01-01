package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.spirv.link.LinkedProgram;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Maps one GL block index to all SDL stage slots that read it, including lowered graphics stages. */
public final class UniformBlockBindings {
    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");
    public static final int MAX_PER_STAGE = 4;
    public static final int MAX_BLOCK_BYTES = 32768;

    /** Immutable link inputs can be shared by cached shaders and multiple programs. */
    public record Block(String name, int binding, int size, String layout) {
        static final Block[] EMPTY = new Block[0];

        boolean isDefault() {
            return SpirvReflector.GLSL_DEFAULT_BLOCK_NAME.equals(name);
        }

        static String layout(long compiler, long type) {
            var layout = new StringBuilder();
            appendMembers(layout, compiler, type);
            return layout.toString();
        }

        private static void appendMembers(StringBuilder layout, long compiler, long type) {
            int id = Spvc.spvc_type_get_base_type_id(type);
            layout.append('{');
            for (int i = 0; i < Spvc.spvc_type_get_num_member_types(type); i++) {
                int memberId = Spvc.spvc_type_get_member_type(type, i);
                long member = Spvc.spvc_compiler_get_type_handle(compiler, memberId);
                int base = Spvc.spvc_type_get_basetype(member);
                layout.append(Spvc.spvc_compiler_get_member_name(compiler, id, i)).append('@')
                    .append(Spvc.spvc_compiler_get_member_decoration(compiler, id, i, Spv.SpvDecorationOffset))
                    .append(':').append(base).append('x').append(Spvc.spvc_type_get_vector_size(member));
                int columns = Spvc.spvc_type_get_columns(member);
                if (columns > 1) {
                    layout.append('x').append(columns)
                        .append(Spvc.spvc_compiler_has_member_decoration(compiler, id, i, Spv.SpvDecorationRowMajor) ? 'r' : 'c')
                        .append(Spvc.spvc_compiler_get_member_decoration(compiler, id, i, Spv.SpvDecorationMatrixStride));
                }
                int dimensions = Spvc.spvc_type_get_num_array_dimensions(member);
                for (int d = 0; d < dimensions; d++) {
                    layout.append('[').append(Spvc.spvc_type_get_array_dimension(member, d)).append(']');
                }
                if (dimensions > 0) layout.append('@')
                    .append(Spvc.spvc_compiler_get_decoration(compiler, memberId, Spv.SpvDecorationArrayStride));
                if (base == Spvc.SPVC_BASETYPE_STRUCT) appendMembers(layout, compiler, member);
                layout.append(';');
            }
            layout.append('}');
        }
    }

    /** Only the binding points are writable after link. */
    public record Stage(Block[] blocks, int[] slots, int defaultSlot) {
        static final Stage EMPTY = new Stage(Block.EMPTY, new int[0], -1);
        private static final int[] DEFAULT_SLOT = {0};

        static Stage link(Block[] blocks) {
            if (blocks.length == 0) return EMPTY;
            if (blocks.length == 1 && blocks[0].isDefault()) return new Stage(blocks, DEFAULT_SLOT, 0);
            int[] slots = new int[blocks.length];
            int defaultSlot = -1;
            for (int i = 0; i < blocks.length; i++) {
                if (blocks[i].isDefault()) defaultSlot = i;
                else slots[i] = blocks[i].binding();
            }
            return new Stage(blocks, slots, defaultSlot);
        }

        public boolean hasNamedBlocks() {
            return blocks.length > (defaultSlot < 0 ? 0 : 1);
        }

        String sizeError() {
            for (Block block : blocks) {
                if (block.size() <= 0 || block.size() > MAX_BLOCK_BYTES) {
                    return "Uniform block " + block.name() + " needs " + block.size()
                        + " bytes, SDL_GPU limit is " + MAX_BLOCK_BYTES;
                }
            }
            return null;
        }
    }

    // Shaderc lowers booleans to unsigned integers. Keep their original field paths for GL interface matching.
    record Fields(List<String> globals, List<String> booleans) {
        static Fields read(GLSLParser.Struct_declaration_listContext fields, boolean anonymous,
                           Map<String, Fields> structures) {
            var globals = new ArrayList<String>();
            var booleans = new ArrayList<String>();
            for (var member : fields.struct_declaration()) {
                String type = member.type_specifier().type_specifier_nonarray().getText();
                Fields nested = structures.get(type);
                for (var field : member.struct_declarator_list().struct_declarator()) {
                    String name = field.IDENTIFIER().getText();
                    if (anonymous) globals.add(name);
                    if (nested != null) {
                        for (String path : nested.booleans()) booleans.add(name + "." + path);
                    } else if (type.equals("bool") || type.equals("bvec2") || type.equals("bvec3") || type.equals("bvec4")) {
                        booleans.add(name);
                    }
                }
            }
            return new Fields(List.copyOf(globals), List.copyOf(booleans));
        }
    }

    private record Linked(Stage stage, int slot, boolean explicit, Fields fields) {
        Block block() { return stage.blocks()[slot]; }
    }

    private final List<String> names = new ArrayList<>();
    private final List<Linked> stages = new ArrayList<>();
    private int reportedBinding = -1;

    /** SDL retains the previous push if a block is omitted. Validate before any stage can write. */
    public boolean validRanges(ContextState state, FrameManager frames, Stage skipped) {
        if (stages.isEmpty()) return true;
        for (int i = 0; i < stages.size(); i++) {
            Linked linked = stages.get(i);
            if (linked.stage() == skipped) continue;
            int binding = linked.stage().slots()[linked.slot()];
            long bytes = frames.uniformBlockBytes(state, binding);
            if (bytes >= linked.block().size()) continue;
            if (reportedBinding != binding) {
                LOG.warn("Skipping program {} because uniform block {} at binding {} needs {} bytes, has {}",
                    state.boundProgram, linked.block().name(), binding, linked.block().size(), bytes);
                reportedBinding = binding;
            }
            return false;
        }
        reportedBinding = -1;
        return true;
    }

    public void prepareGpuBlocks(ContextState state, FrameManager frames) {
        for (int i = 0; i < stages.size(); i++) {
            Linked linked = stages.get(i);
            frames.prepareUniformBlock(state, linked.stage().slots()[linked.slot()], linked.block().size());
        }
    }

    void add(Stage stage, Set<String> explicit, Map<String, Fields> declarations) {
        if (!stage.hasNamedBlocks()) return;
        for (int i = 0; i < stage.blocks().length; i++) {
            if (i == stage.defaultSlot()) continue;
            String name = stage.blocks()[i].name();
            if (!names.contains(name)) names.add(name);
            boolean hasBinding = explicit.contains(name);
            if (!hasBinding) stage.slots()[i] = 0;
            stages.add(new Linked(stage, i, hasBinding, declarations.get(name)));
        }
    }

    void include(UniformBlockBindings program) {
        for (String name : program.names) if (!names.contains(name)) names.add(name);
        stages.addAll(program.stages);
    }

    /** One explicit qualifier sets the initial binding of every matching declaration, including implicit ones. */
    String resolve(LinkedProgram program) {
        if (names.isEmpty()) return null;
        Map<String, String> globals = new HashMap<>();
        for (int index = 0; index < names.size(); index++) {
            String name = names.get(index);
            int initial = -1;
            Linked first = null;
            for (Linked linked : stages) {
                Block block = linked.block();
                if (!name.equals(block.name())) continue;
                if (linked.fields() == null) return "Missing uniform block declaration for " + name;
                if (first == null) {
                    first = linked;
                    for (String field : linked.fields().globals()) {
                        String previous = globals.putIfAbsent(field, name);
                        if (previous != null) return "Uniform " + field + " occurs in both " + previous + " and " + name;
                        if (program.nameToLocation.containsKey(field) || program.allSamplerNames.contains(field)
                            || program.allImageNames.contains(field)) return "Uniform " + field + " conflicts with block " + name;
                    }
                } else if (first.block().size() != block.size() || !first.block().layout().equals(block.layout())
                    || !first.fields().equals(linked.fields())) {
                    return "Uniform block layout mismatch for " + name;
                }
                if (!linked.explicit()) continue;
                if (block.binding() < 0 || block.binding() >= ContextState.MAX_INDEXED_BUFFERS)
                    return "Uniform block " + name + " binding out of range: " + block.binding();
                if (initial >= 0 && initial != block.binding()) return "Uniform block binding mismatch for " + name;
                initial = block.binding();
            }
            if (initial >= 0) bind(index, initial);
        }
        return null;
    }

    public int index(String name) {
        return names.indexOf(GlslVulkanPreprocess.targetName(name));
    }

    public int binding(String name, int defaultBinding) {
        for (Linked stage : stages) {
            if (name.equals(stage.block().name())) return stage.stage().slots()[stage.slot()];
        }
        return defaultBinding;
    }

    public int count() {
        return names.size();
    }

    public int maxNameLength() {
        int longest = 0;
        for (String name : names) longest = Math.max(longest, GlslVulkanPreprocess.sourceName(name).length() + 1);
        return longest;
    }

    public boolean bind(int index, int binding) {
        String name = names.get(index);
        boolean changed = false;
        for (Linked linked : stages) {
            int[] slots = linked.stage().slots();
            if (name.equals(linked.block().name()) && slots[linked.slot()] != binding) {
                slots[linked.slot()] = binding;
                changed = true;
            }
        }
        return changed;
    }

    public int firstBinding() {
        if (stages.isEmpty()) return -1;
        Linked first = stages.get(0);
        return first.stage().slots()[first.slot()];
    }
}

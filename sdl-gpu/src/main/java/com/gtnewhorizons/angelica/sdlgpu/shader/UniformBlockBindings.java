package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Maps one GL block index to all SDL stage slots that read it, including lowered graphics stages. */
public final class UniformBlockBindings {
    public static final int MAX_PER_STAGE = 4;
    public static final int MAX_BLOCK_BYTES = 32768;

    /** Immutable link inputs can be shared by cached shaders and multiple programs. */
    public record Block(String name, int binding, int size) {
        static final Block[] EMPTY = new Block[0];

        boolean isDefault() {
            return SpirvReflector.GLSL_DEFAULT_BLOCK_NAME.equals(name);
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

    private record Linked(Stage stage, int explicitMask) {}

    private final List<String> names = new ArrayList<>();
    private final List<Linked> stages = new ArrayList<>();

    void add(Stage stage, Set<String> explicit) {
        if (!stage.hasNamedBlocks()) return;
        int mask = 0;
        for (int i = 0; i < stage.blocks().length; i++) {
            if (i == stage.defaultSlot()) continue;
            String name = stage.blocks()[i].name();
            if (!names.contains(name)) names.add(name);
            if (explicit.contains(name)) mask |= 1 << i;
            else stage.slots()[i] = 0;
        }
        stages.add(new Linked(stage, mask));
    }

    void include(UniformBlockBindings program) {
        for (String name : program.names) if (!names.contains(name)) names.add(name);
        stages.addAll(program.stages);
    }

    /** One explicit qualifier sets the initial binding of every matching declaration, including implicit ones. */
    String resolve() {
        for (int index = 0; index < names.size(); index++) {
            String name = names.get(index);
            int initial = -1;
            int size = -1;
            for (Linked linked : stages) {
                Block[] blocks = linked.stage().blocks();
                for (int i = 0; i < blocks.length; i++) {
                    Block block = blocks[i];
                    if (!name.equals(block.name())) continue;
                    if (size >= 0 && size != block.size()) return "Uniform block size mismatch for " + name;
                    size = block.size();
                    if ((linked.explicitMask() & (1 << i)) == 0) continue;
                    if (block.binding() < 0 || block.binding() >= ContextState.MAX_INDEXED_BUFFERS) {
                        return "Uniform block " + name + " binding out of range: " + block.binding();
                    }
                    if (initial >= 0 && initial != block.binding()) return "Uniform block binding mismatch for " + name;
                    initial = block.binding();
                }
            }
            if (initial >= 0) bind(index, initial);
        }
        return null;
    }

    public int index(String name) {
        return names.indexOf(name);
    }

    public int count() {
        return names.size();
    }

    public int maxNameLength() {
        int longest = 0;
        for (String name : names) longest = Math.max(longest, name.length() + 1);
        return longest;
    }

    public boolean bind(int index, int binding) {
        String name = names.get(index);
        boolean changed = false;
        for (Linked linked : stages) {
            Stage stage = linked.stage();
            for (int i = 0; i < stage.blocks().length; i++) {
                if (name.equals(stage.blocks()[i].name()) && stage.slots()[i] != binding) {
                    stage.slots()[i] = binding;
                    changed = true;
                }
            }
        }
        return changed;
    }

    public int firstBinding() {
        if (stages.isEmpty()) return -1;
        Stage first = stages.get(0).stage();
        return first.slots()[first.defaultSlot() == 0 ? 1 : 0];
    }
}

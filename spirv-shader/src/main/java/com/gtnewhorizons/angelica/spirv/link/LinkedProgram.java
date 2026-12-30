package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector.BLOCK_COUNT;
import static com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector.BLOCK_PER_FRAME;
import static com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector.BLOCK_PER_PASS;

public class LinkedProgram {
    public final StageProgram vertex;
    public final StageProgram tessControl;
    public final StageProgram tessEval;
    public final StageProgram geometryStage;
    public final StageProgram fragment;
    public final StageProgram compute;
    public final StageProgram[] stages;
    private StageProgram[] uniformStages = new StageProgram[0];
    private byte[] booleanWidths = EMPTY_KIND;

    public ByteBuffer computeSpirv;
    public ByteBuffer fragmentSpirv;
    public ByteBuffer vertexSpirv;
    public List<String> fragmentSamplerNames = List.of();
    public List<String> vertexSamplerNames = List.of();
    public List<String> fragmentImageNames = List.of();
    public List<String> vertexImageNames = List.of();
    public boolean[] fragmentImageIsMovedSampler = NO_FLAGS;
    public boolean[] vertexImageIsMovedSampler = NO_FLAGS;
    public boolean[] fragmentMovedSamplerRead = NO_FLAGS;
    public boolean[] vertexMovedSamplerRead = NO_FLAGS;
    public boolean hasReadMovedSamplers;
    public final HashSet<String> allImageNames = new HashSet<>();
    public String infoLog = "";
    public boolean linked;
    public final Int2ObjectOpenHashMap<String> locationToName = new Int2ObjectOpenHashMap<>();
    public final Int2ObjectOpenHashMap<UniformMemberInfo> fragmentMemberInfo;
    public final Int2ObjectOpenHashMap<UniformMemberInfo> locationToMemberInfo = new Int2ObjectOpenHashMap<>();
    public final Int2ObjectOpenHashMap<UniformMemberInfo> vertexMemberInfo;

    @SuppressWarnings("unchecked")
    public final Int2ObjectOpenHashMap<UniformMemberInfo>[] blockMemberInfo = new Int2ObjectOpenHashMap[] { new Int2ObjectOpenHashMap<>(), new Int2ObjectOpenHashMap<>() };
    public final UniformMemberInfo[][] blockInfoBySlot = { EMPTY_INFO, EMPTY_INFO };
    public final int[] blockSize = new int[BLOCK_COUNT];
    public final int[] blockBinding = { -1, -1 };

    public UniformMemberInfo anyBlockMemberInfo(int loc) {
        final UniformMemberInfo m = blockMemberInfo[BLOCK_PER_FRAME].get(loc);
        return m != null ? m : blockMemberInfo[BLOCK_PER_PASS].get(loc);
    }

    public UniformMemberInfo memberInfo(int slot) {
        for (int b = 0; b < BLOCK_COUNT; b++) {
            final UniformMemberInfo info = blockInfoBySlot[b][slot];
            if (info != null) return info;
        }
        for (StageProgram stage : uniformStages) {
            final UniformMemberInfo info = stage.infoBySlot[slot];
            if (info != null) return info;
        }
        return null;
    }

    static final UniformMemberInfo[] EMPTY_INFO = new UniformMemberInfo[0];

    public UniformMemberInfo[] vsInfoBySlot;
    public UniformMemberInfo[] fsInfoBySlot;
    public int uniformSlotCount;
    final Int2IntOpenHashMap arrayLenByLocation = new Int2IntOpenHashMap();
    public int[] arrayIndexBySlot = EMPTY_UNITS;
    public int[] arrayLenBySlot = EMPTY_UNITS;
    private int[][] splitOpaqueSlots;
    public final int[] vertexInputBaseType;
    public final int[] vertexInputVecSize;
    public final String[] vertexInputName;
    public final Object2IntOpenHashMap<String> attribLocationBindings = newLocMap();
    public final Object2IntOpenHashMap<String> resolvedAttribLocations = newLocMap();
    public final Object2IntOpenHashMap<String> nameToLocation = newLocMap();
    public final Object2IntOpenHashMap<String> imageTextureUnits = newLocMap();
    public final Object2IntOpenHashMap<String> samplerTextureUnits = newLocMap();

    public static final byte LOCATION_KIND_PLAIN = 0;
    public static final byte LOCATION_KIND_SAMPLER = 1;
    public static final byte LOCATION_KIND_IMAGE = 2;

    public byte[] locationKind = EMPTY_KIND;
    public String[] locationName = EMPTY_NAMES;
    public int[] locationSamplerUnit = EMPTY_UNITS;

    public static final int[] EMPTY_UNITS = new int[0];
    public static final boolean[] NO_FLAGS = new boolean[0];
    private static final byte[] EMPTY_KIND = new byte[0];
    private static final String[] EMPTY_NAMES = new String[0];

    private static Object2IntOpenHashMap<String> newLocMap() {
        final Object2IntOpenHashMap<String> m = new Object2IntOpenHashMap<>();
        m.defaultReturnValue(-1);
        return m;
    }
    public final HashSet<String> allSamplerNames = new HashSet<>();
    private List<String> activeUniformNames;
    List<String> activeAttribNames;

    public List<String> getActiveUniformNames() {
        if (activeUniformNames == null) {
            activeUniformNames = new ObjectArrayList<>(nameToLocation.keySet());
            if (splitOpaqueSlots != null) activeUniformNames.removeIf(name -> arrayIndexBySlot[nameToLocation.getInt(name)] > 0);
            Collections.sort(activeUniformNames);
        }
        return activeUniformNames;
    }
    public List<String> getActiveAttribNames() {
        if (activeAttribNames == null) {
            activeAttribNames = new ObjectArrayList<>(linked ? resolvedAttribLocations.keySet() : attribLocationBindings.keySet());
            Collections.sort(activeAttribNames);
        }
        return activeAttribNames;
    }

    public int getAttribGlType(String name) {
        final int loc = resolvedAttribLocations.getInt(name);
        if (loc < 0 || loc >= vertexInputVecSize.length) return GL20.GL_FLOAT_VEC4;
        final int vec = Math.max(1, vertexInputVecSize[loc]);
        final int base = vertexInputBaseType[loc];
        if (base == Spvc.SPVC_BASETYPE_INT32) {
            return switch (vec) {
                case 1 -> GL11.GL_INT;
                case 2 -> GL20.GL_INT_VEC2;
                case 3 -> GL20.GL_INT_VEC3;
                default -> GL20.GL_INT_VEC4;
            };
        }
        if (base == Spvc.SPVC_BASETYPE_UINT32) {
            return switch (vec) {
                case 1 -> GL11.GL_UNSIGNED_INT;
                case 2 -> GL30.GL_UNSIGNED_INT_VEC2;
                case 3 -> GL30.GL_UNSIGNED_INT_VEC3;
                default -> GL30.GL_UNSIGNED_INT_VEC4;
            };
        }
        return switch (vec) {
            case 1 -> GL11.GL_FLOAT;
            case 2 -> GL20.GL_FLOAT_VEC2;
            case 3 -> GL20.GL_FLOAT_VEC3;
            default -> GL20.GL_FLOAT_VEC4;
        };
    }
    public int fragmentUboSize;
    public int nextUniformLocation = 0;
    public int vertexInputMask;
    public int vertexUboSize;

    public void resetUniformLayout() {
        nextUniformLocation = 0;
        uniformSlotCount = 0;
        splitOpaqueSlots = null;
        booleanWidths = EMPTY_KIND;
        vertexUboSize = 0;
        fragmentUboSize = 0;
        activeUniformNames = null;
        activeAttribNames = null;
        nameToLocation.clear();
        locationToName.clear();
        locationToMemberInfo.clear();
        arrayLenByLocation.clear();
        for (StageProgram stage : stages) {
            stage.uboSize = 0;
            stage.memberInfo.clear();
            stage.infoBySlot = EMPTY_INFO;
        }
        uniformStages = new StageProgram[0];
        samplerTextureUnits.clear();
        for (int b = 0; b < BLOCK_COUNT; b++) {
            blockSize[b] = 0;
            blockBinding[b] = -1;
            blockMemberInfo[b].clear();
        }
    }

    public StageProgram secondUniformStage() {
        return compute.reflection != StageReflection.EMPTY ? compute : fragment;
    }

    public boolean isBooleanUniform(int slot) {
        return booleanWidth(slot) != 0;
    }

    public int booleanWidth(int slot) {
        return booleanWidths.length == 0 ? 0 : booleanWidths[slot];
    }

    /** Shaderc assigns one descriptor per element of an opaque array inside a structure. */
    public static String splitOpaqueBase(String name) {
        if (!name.endsWith("]") || name.indexOf('.') < 0) return null;
        return name.substring(0, name.lastIndexOf('['));
    }

    /** GL array order can differ from both the descriptor order and the uniform locations. */
    public int[] splitOpaqueSlots(int location) {
        return splitOpaqueSlots == null ? null : splitOpaqueSlots[location];
    }

    private Collection<IntArrayList> linkSplitOpaqueArrays() {
        Map<String, IntArrayList> arrays = null;
        for (var it = FastutilIterators.fastIterator(nameToLocation); it.hasNext();) {
            var entry = it.next();
            String name = entry.getKey();
            String base = splitOpaqueBase(name);
            if (base == null || !allSamplerNames.contains(name) && !allImageNames.contains(name)) continue;
            if (arrays == null) arrays = new HashMap<>();
            arrays.computeIfAbsent(base, key -> new IntArrayList()).add(entry.getIntValue());
        }
        if (arrays == null) return List.of();

        // GL exposes the full array even if a stage only reads one descriptor.
        for (var stage : stages) {
            for (String resource : stage.reflection.unusedOpaqueNames()) {
                String name = SamplerOverflow.originalName(resource);
                if (nameToLocation.containsKey(name)) continue;
                var slots = arrays.get(splitOpaqueBase(name));
                if (slots == null) continue;
                boolean sampler = allSamplerNames.contains(locationToName.get(slots.getInt(0)));
                (sampler ? allSamplerNames : allImageNames).add(name);
                slots.add(ProgramLinker.ensureLocation(this, name));
            }
        }
        return arrays.values();
    }

    public void buildUniformSlotArrays() {
        var opaqueArrays = linkSplitOpaqueArrays();
        final int n = nextUniformLocation;
        uniformSlotCount = n;
        locationKind = new byte[n];
        locationName = new String[n];
        locationSamplerUnit = new int[n];
        Arrays.fill(locationSamplerUnit, -1);
        for (int loc = 0; loc < n; loc++) {
            final String name = locationToName.get(loc);
            locationName[loc] = name;
            if (name != null && allSamplerNames.contains(name)) {
                locationKind[loc] = LOCATION_KIND_SAMPLER;
            } else if (name != null && allImageNames.contains(name)) {
                locationKind[loc] = LOCATION_KIND_IMAGE;
            } else {
                locationKind[loc] = LOCATION_KIND_PLAIN;
            }
        }
        arrayIndexBySlot = new int[n];
        arrayLenBySlot = new int[n];
        splitOpaqueSlots = opaqueArrays.isEmpty() ? null : new int[n][];
        for (var slots : opaqueArrays) {
            int[] ordered = new int[slots.size()];
            for (int i = 0; i < slots.size(); i++) {
                int slot = slots.getInt(i);
                int index = UniformNames.arrayIndex(locationName[slot]);
                ordered[index] = slot;
                arrayIndexBySlot[slot] = index;
                splitOpaqueSlots[slot] = ordered;
            }
        }
        for (var it = FastutilIterators.fastIterator(arrayLenByLocation); it.hasNext(); ) {
            final var e = it.next();
            final int base = e.getIntKey();
            final int len = e.getIntValue();
            for (int i = 0; i < len; i++) {
                arrayLenBySlot[base + i] = len;
                arrayIndexBySlot[base + i] = i;
            }
        }
        booleanWidths = EMPTY_KIND;
        for (int b = 0; b < BLOCK_COUNT; b++) {
            blockInfoBySlot[b] = new UniformMemberInfo[n];
            for (var it = FastutilIterators.fastIterator(blockMemberInfo[b]); it.hasNext(); ) {
                final var e = it.next();
                fillSlots(blockInfoBySlot[b], e.getIntKey(), e.getValue());
            }
        }
        final List<StageProgram> withUniforms = new ObjectArrayList<>(stages.length);
        final StageProgram secondStorageStage = secondUniformStage();
        for (StageProgram stage : stages) {
            // A single descriptor can represent both GL names for a one-element resource array.
            for (var declaration : stage.reflection.declarations()) {
                if (!declaration.singleElementArray()) continue;
                int slot = nameToLocation.getInt(declaration.name());
                if (slot >= 0 && locationKind[slot] != LOCATION_KIND_PLAIN) arrayLenBySlot[slot] = 1;
            }
            final boolean hasMembers = !stage.memberInfo.isEmpty();
            stage.infoBySlot = hasMembers || stage == vertex || stage == secondStorageStage ? new UniformMemberInfo[n] : EMPTY_INFO;
            if (!hasMembers) continue;
            withUniforms.add(stage);
            for (var it = FastutilIterators.fastIterator(stage.memberInfo); it.hasNext(); ) {
                final var e = it.next();
                fillSlots(stage.infoBySlot, e.getIntKey(), e.getValue());
            }
        }
        uniformStages = withUniforms.toArray(StageProgram[]::new);
        vsInfoBySlot = vertex.infoBySlot;
        fsInfoBySlot = secondStorageStage.infoBySlot;
    }

    private void fillSlots(UniformMemberInfo[] bySlot, int base, UniformMemberInfo info) {
        final int n = bySlot.length;
        if (base < 0 || base >= n) return;
        bySlot[base] = info;
        final int len = arrayLenBySlot[base];
        if (info.baseType() == Spvc.SPVC_BASETYPE_BOOLEAN) {
            if (booleanWidths == EMPTY_KIND) booleanWidths = new byte[n];
            Arrays.fill(booleanWidths, base, base + Math.max(1, len), (byte) info.vectorSize());
        }
        for (int i = 1; i < len; i++) bySlot[base + i] = info.element(i);
    }

    public LinkedProgram(int maxVertexAttribs) {
        final ShaderType[] types = ShaderType.values();
        stages = new StageProgram[types.length];
        for (ShaderType type : types) stages[type.ordinal()] = new StageProgram(type);
        vertex = stages[ShaderType.VERTEX.ordinal()];
        tessControl = stages[ShaderType.TESSELATION_CONTROL.ordinal()];
        tessEval = stages[ShaderType.TESSELATION_EVAL.ordinal()];
        geometryStage = stages[ShaderType.GEOMETRY.ordinal()];
        fragment = stages[ShaderType.FRAGMENT.ordinal()];
        compute = stages[ShaderType.COMPUTE.ordinal()];
        vertexMemberInfo = vertex.memberInfo;
        fragmentMemberInfo = fragment.memberInfo;
        vertexInputBaseType = new int[maxVertexAttribs];
        vertexInputVecSize = new int[maxVertexAttribs];
        vertexInputName = new String[maxVertexAttribs];
    }
}

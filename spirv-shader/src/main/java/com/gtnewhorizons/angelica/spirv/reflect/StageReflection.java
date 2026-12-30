package com.gtnewhorizons.angelica.spirv.reflect;

import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;

import java.util.ArrayList;
import java.util.List;

public record StageReflection(
    ResourceCounts counts,
    List<String> samplerNames,      // SAMPLED_IMAGE, sorted by binding (post-remap)
    List<String> unusedOpaqueNames, // Inactive resources still occupy native descriptor slots.
    List<String> extraUniformNames, // SEPARATE_SAMPLERS - registered in nameToLocation only
    List<String> storageImageNames, // SEPARATE_IMAGE + STORAGE_IMAGE (RO + RW), sorted by binding (post-remap)
    int uboSize,                    // default UBO size in bytes, 0 if absent
    List<UboMember> uboMembers,     // members of the default UBO
    List<StageVariable> inputs,
    List<StageVariable> outputs,
    int maxOutputLocation,          // FS only; highest fragment output location, -1 if none
    int numReadonlyStorageBuffers,
    int numReadwriteStorageBuffers,
    int numReadonlyStorageTextures,
    int numReadwriteStorageTextures,
    BlockReflection[] blocks,
    boolean hasFlatInputs,
    List<UniformDeclaration> declarations
) {
    /** Complete structure layouts and opaque types survive pruning of unused fields. */
    public record UniformDeclaration(String name, String type, boolean structure, boolean singleElementArray) {}

    /** Accessing one element activates the whole innermost array in GL. */
    public boolean activeOpaque(String resource) {
        if (!unusedOpaqueNames.contains(resource)) return true;
        if (!resource.endsWith("]")) return false;
        String name = SamplerOverflow.originalName(resource);
        String row = name.substring(0, name.lastIndexOf('[') + 1);
        for (var declaration : declarations) {
            if (!declaration.structure() && declaration.name().startsWith(row)) return true;
        }
        return false;
    }

    /** Inactive rows still participate in cross-stage type checks and binding offsets. */
    public List<Integer> opaqueDimensions(String uniform) {
        String prefix = uniform + "[";
        List<Integer> dimensions = new ArrayList<>();
        for (var resources : List.of(samplerNames, storageImageNames)) {
            for (String resource : resources) {
                String name = SamplerOverflow.originalName(resource);
                if (!name.startsWith(prefix) || name.indexOf('.') >= 0) continue;
                int start = prefix.length();
                for (int i = 0; start < name.length(); i++) {
                    int end = name.indexOf(']', start);
                    int length = Integer.parseInt(name.substring(start, end)) + 1;
                    if (dimensions.size() == i) dimensions.add(length);
                    else dimensions.set(i, Math.max(dimensions.get(i), length));
                    start = end + 2;
                }
            }
        }
        return dimensions;
    }

    public static final StageReflection EMPTY = new StageReflection(
        ResourceCounts.EMPTY, List.of(), List.of(), List.of(), List.of(), 0, List.of(), List.of(), List.of(),
        -1, 0, 0, 0, 0, BlockReflection.emptyBlocks(), false, List.of());
}

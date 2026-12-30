package com.gtnewhorizons.angelica.spirv.reflect;

import java.util.List;

public record StageReflection(
    ResourceCounts counts,
    List<String> samplerNames,      // SAMPLED_IMAGE, sorted by binding (post-remap)
    List<String> comparisonSamplers2D,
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
    public record UniformDeclaration(String name, String type, boolean structure) {}

    public static final StageReflection EMPTY = new StageReflection(
        ResourceCounts.EMPTY, List.of(), List.of(), List.of(), List.of(), List.of(), 0, List.of(), List.of(), List.of(),
        -1, 0, 0, 0, 0, BlockReflection.emptyBlocks(), false, List.of());
}

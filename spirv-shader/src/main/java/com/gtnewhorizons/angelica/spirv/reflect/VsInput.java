package com.gtnewhorizons.angelica.spirv.reflect;

/** Inactive inputs occupy zero slots. Explicit locations take precedence over API bindings. */
public record VsInput(String name, int binaryOffset, int originalLocation, int vecSize, int baseType, int slots, boolean explicit) {}

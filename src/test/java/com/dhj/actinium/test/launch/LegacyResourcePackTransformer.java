package com.dhj.actinium.test.launch;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;

/** Reproduces the Forge resource pack APIs on the Cleanroom test classpath. */
public final class LegacyResourcePackTransformer implements IClassTransformer {
    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        String getter = switch (transformedName) {
            case "net.minecraft.client.resources.LegacyV2Adapter" -> "getUnadaptedPack";
            case "net.minecraft.client.resources.AbstractResourcePack" -> "getResourcePackFile";
            default -> null;
        };
        if (getter == null) {
            return bytes;
        }
        var resourcePack = new ClassNode();
        new ClassReader(bytes).accept(resourcePack, 0);
        resourcePack.methods.removeIf(method -> method.name.equals(getter) && method.desc.startsWith("()"));
        var writer = new ClassWriter(0);
        resourcePack.accept(writer);
        return writer.toByteArray();
    }
}

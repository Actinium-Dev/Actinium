package com.dhj.actinium.test.launch;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;

/** Reproduces the Forge adapter API on the Cleanroom test classpath. */
public final class LegacyResourcePackTransformer implements IClassTransformer {
    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (!"net.minecraft.client.resources.LegacyV2Adapter".equals(transformedName)) {
            return bytes;
        }
        var adapter = new ClassNode();
        new ClassReader(bytes).accept(adapter, 0);
        adapter.methods.removeIf(method -> method.name.equals("getUnadaptedPack")
                && method.desc.equals("()Lnet/minecraft/client/resources/IResourcePack;"));
        var writer = new ClassWriter(0);
        adapter.accept(writer);
        return writer.toByteArray();
    }
}

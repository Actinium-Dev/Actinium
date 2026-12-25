package com.dhj.actinium.mixins;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import static org.junit.jupiter.api.Assertions.*;

class DragonCoreMixinConfigPluginTest {
    @Test
    void reusedNameAndPartialCallSitesAreNotRenderers() {
        ClassNode node = new ClassNode();
        node.name = "eos/moe/dragoncore/bt";
        node.superName = "java/lang/Object";
        String mixin = "dragoncore.MixinDragonCoreFontRenderer";
        assertFalse(DragonCoreMixinConfigPlugin.supports(node, mixin));
        node.superName = "net/minecraft/client/gui/FontRenderer";
        MethodNode method = new MethodNode(0, "func_78255_a", "(Ljava/lang/String;Z)V", null, null);
        node.methods.add(method);
        for (int i = 0; i < 2; i++) {
            assertFalse(DragonCoreMixinConfigPlugin.supports(node, mixin));
            method.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, node.name, "func_181559_a", "(CZ)F", false));
            method.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "eos/moe/dragoncore/gw", "ALLATORIxDEMO", "(Ljava/lang/String;)V", false));
            method.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "eos/moe/dragoncore/io", "ALLATORIxDEMO", "(FFFFFFFF)V", false));
        }
        assertTrue(DragonCoreMixinConfigPlugin.supports(node, mixin));
        assertFalse(DragonCoreMixinConfigPlugin.supports(node, "dragoncore.MixinDragonCoreEntityPreview"));
    }
}

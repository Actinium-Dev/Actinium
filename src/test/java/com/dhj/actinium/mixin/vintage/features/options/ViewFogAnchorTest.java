package com.dhj.actinium.mixin.vintage.features.options;

import net.minecraft.client.renderer.EntityRenderer;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.util.Annotations;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ViewFogAnchorTest {
    @Test
    void vanillaAndBetterFpsEachHaveOneResetAndOneHookPerBranch() throws IOException {
        ClassNode renderer = read(EntityRenderer.class);
        ClassNode mixin = read(MixinEntityRenderer.class);
        checkAnchors(renderer, mixin, "setupFog");

        // BetterFps 1.4.8 with fog=false moves the entire Forge body. Other passes can return early.
        MethodNode body = method(renderer, "setupFog");
        MethodNode entry = new MethodNode(body.access, body.name, body.desc, null, null);
        body.name = "a_BetterFps";
        entry.visitVarInsn(Opcodes.ALOAD, 0);
        entry.visitVarInsn(Opcodes.ILOAD, 1);
        entry.visitVarInsn(Opcodes.FLOAD, 2);
        entry.visitMethodInsn(Opcodes.INVOKEVIRTUAL, renderer.name, body.name, body.desc, false);
        entry.visitInsn(Opcodes.RETURN);
        renderer.methods.add(entry);
        checkAnchors(renderer, mixin, body.name);
    }

    private static void checkAnchors(ClassNode renderer, ClassNode mixin, String body) {
        AnnotationNode reset = injection(mixin, "actinium$clearViewFog");
        assertEquals(List.of("setupFog(IF)V"), selectors(reset));
        assertEquals("HEAD", Annotations.<String>getValue(first(reset, "at"), "value"));
        for (String name : List.of("actinium$markBlindnessFog", "actinium$applyModernLavaFog")) {
            AnnotationNode inject = injection(mixin, name);
            AnnotationNode slice = first(inject, "slice");
            AnnotationNode to = Annotations.getValue(slice, "to");
            String start = Annotations.getValue(Annotations.<AnnotationNode>getValue(slice, "from"), "target");
            String end = to == null ? null : Annotations.getValue(to, "target");
            AnnotationNode at = first(inject, "at");
            String target = Annotations.getValue(at, "target");
            int hits = 0;
            for (MethodNode method : renderer.methods) {
                if (!selectors(inject).contains(method.name + method.desc)) continue;
                boolean inside = false;
                for (var insn : method.instructions) {
                    if (insn instanceof FieldInsnNode field) {
                        String id = "L" + field.owner + ";" + field.name + ":" + field.desc;
                        if (id.equals(end)) break;
                        if (id.equals(start)) inside = true;
                    } else if (inside && insn instanceof MethodInsnNode call
                        && target.equals("L" + call.owner + ";" + call.name + call.desc)) {
                        assertEquals(body, method.name);
                        hits++;
                    }
                }
            }
            assertEquals(1, hits, name + " in " + body);
        }
    }

    private static AnnotationNode injection(ClassNode mixin, String name) {
        AnnotationNode inject = Annotations.getVisible(method(mixin, name), Inject.class);
        assertNotNull(inject);
        assertEquals(1, Annotations.<Integer>getValue(inject, "require").intValue());
        assertEquals(1, Annotations.<Integer>getValue(inject, "allow").intValue());
        return inject;
    }

    private static List<String> selectors(AnnotationNode inject) {
        return Annotations.getValue(inject, "method");
    }

    private static AnnotationNode first(AnnotationNode node, String key) {
        return Annotations.<List<AnnotationNode>>getValue(node, key).get(0);
    }

    private static MethodNode method(ClassNode owner, String name) {
        return owner.methods.stream().filter(m -> name.equals(m.name)).findFirst().orElseThrow();
    }

    private static ClassNode read(Class<?> type) throws IOException {
        try (var in = type.getResourceAsStream(type.getSimpleName() + ".class")) {
            assertNotNull(in);
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        }
    }
}

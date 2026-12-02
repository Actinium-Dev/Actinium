package com.dhj.actinium.loading.fml.transformers;

import net.minecraft.client.renderer.EntityRenderer;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuiWorldFrameTransformerTest {
    @Test
    void cachedPathRejoinsAfterPostProcessingAndBeforeTheOverlay() throws Exception {
        ClassNode type = new ClassNode();
        String name = EntityRenderer.class.getName();
        try (InputStream stream = EntityRenderer.class.getResourceAsStream("EntityRenderer.class")) {
            assertNotNull(stream);
            byte[] transformed = new GuiWorldFrameTransformer().transform(name, name, stream.readAllBytes());
            new ClassReader(transformed).accept(type, 0);
        }
        MethodNode method = type.methods.stream().filter(m -> m.name.equals("updateCameraAndRender")).findFirst().orElseThrow();
        new Analyzer<>(new BasicVerifier()).analyze(type.name, method);
        MethodInsnNode gate = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && call.name.equals("restoreIfReusable")) gate = call;
        }
        assertNotNull(gate);
        JumpInsnNode branch = (JumpInsnNode) gate.getNext();
        List<String> skipped = calls(branch.getNext(), branch.label);
        assertTrue(skipped.contains("renderWorld"));
        assertTrue(skipped.contains("renderEntityOutlineFramebuffer"));
        assertTrue(skipped.contains("render"));
        List<String> resumed = calls(branch.label, null);
        assertEquals("finishWorldPass", resumed.getFirst());
        assertTrue(resumed.contains("renderItemActivation"));
        assertTrue(resumed.contains("renderGameOverlay"));
        assertTrue(resumed.contains("drawScreen"));
    }

    private static List<String> calls(AbstractInsnNode from, AbstractInsnNode until) {
        List<String> names = new ArrayList<>();
        for (AbstractInsnNode insn = from; insn != until; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode call) names.add(call.name);
        }
        return names;
    }
}

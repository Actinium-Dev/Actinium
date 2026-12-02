package com.dhj.actinium.loading.fml.transformers;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Branches around the complete world pass, including replacement renderers and post-processing. */
public final class GuiWorldFrameTransformer implements IClassTransformer {
    private static final String HOOK = "com/dhj/actinium/render/fps/GuiWorldFrames";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !"net.minecraft.client.renderer.EntityRenderer".equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode type = new ClassNode();
        reader.accept(type, 0);
        for (MethodNode method : type.methods) {
            if (method.desc.equals("(FJ)V")
                && (method.name.equals("updateCameraAndRender") || method.name.equals("func_181560_a"))) {
                instrument(method);
                ClassWriter writer = new ClassWriter(reader, 0);
                type.accept(writer);
                return writer.toByteArray();
            }
        }
        throw new IllegalStateException("Missing EntityRenderer.updateCameraAndRender");
    }

    private static void instrument(MethodNode method) {
        AbstractInsnNode budgetStore = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && call.owner.equals("java/lang/Math")
                && call.name.equals("max") && call.desc.equals("(JJ)J")) {
                budgetStore = nextInstruction(insn);
            }
            if (budgetStore == null || budgetStore.getOpcode() != Opcodes.LSTORE) continue;
            if (insn instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETSTATIC
                && field.owner.equals("net/minecraft/client/renderer/OpenGlHelper")
                && (field.name.equals("shadersSupported") || field.name.equals("field_148824_g"))
                && nextInstruction(field) instanceof JumpInsnNode postProcessing && postProcessing.getOpcode() == Opcodes.IFEQ) {
                // Both paths have initialized the render budget locals and reach the existing empty-stack frame.
                InsnList gate = new InsnList();
                gate.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "restoreIfReusable", "()Z", false));
                gate.add(new JumpInsnNode(Opcodes.IFNE, postProcessing.label));
                method.instructions.insert(budgetStore, gate);
                method.instructions.insertBefore(nextInstruction(postProcessing.label),
                    new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "finishWorldPass", "()V", false));
                return;
            }
        }
        throw new IllegalStateException("Missing world render budget or post-processing boundary in " + method.name);
    }

    private static AbstractInsnNode nextInstruction(AbstractInsnNode insn) {
        do {
            insn = insn.getNext();
        } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }
}

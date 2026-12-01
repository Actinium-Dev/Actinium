package com.dhj.actinium.loading.fml.transformers;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

/** Replaces living-render event allocation and posting with typed listener-aware calls. */
public final class LivingRenderEventsTransformer implements ExplicitClassTransformer {
    public static final String TARGET = "net.minecraft.client.renderer.entity.RenderLivingBase";
    private static final String EVENT = "net/minecraftforge/client/event/RenderLivingEvent$";
    private static final String BUS = "net/minecraftforge/fml/common/eventhandler/EventBus";
    private static final String POST = "(Lnet/minecraftforge/fml/common/eventhandler/Event;)Z";
    private static final String HOOK = "com/dhj/actinium/render/entity/LivingRenderEvents";
    private static final Logger LOGGER = LogManager.getLogger("Actinium");

    @Override
    public byte[] transform(byte[] bytes) {
        return transform(TARGET, TARGET, bytes);
    }

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !(TARGET.equals(name) || TARGET.equals(transformedName))) return bytes;
        try {
            final ClassReader reader = new ClassReader(bytes);
            final ClassNode node = new ClassNode();
            reader.accept(node, 0);
            int replaced = 0;
            int existing = 0;
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode instruction : method.instructions.toArray()) {
                    if (!(instruction instanceof MethodInsnNode call)) continue;
                    if (call.getOpcode() == Opcodes.INVOKESTATIC && HOOK.equals(call.owner)) {
                        existing++;
                        continue;
                    }
                    if (call.getOpcode() != Opcodes.INVOKESPECIAL || !"<init>".equals(call.name)) continue;
                    final String hook = hookFor(call.owner);
                    if (hook == null) continue;
                    validateArguments(call, hook);
                    final AbstractInsnNode next = nextInstruction(call);
                    if (!(next instanceof MethodInsnNode post) || post.getOpcode() != Opcodes.INVOKEVIRTUAL
                        || !BUS.equals(post.owner) || !"post".equals(post.name) || !POST.equals(post.desc)) {
                        throw new IllegalStateException("Living-render event constructor is not followed by EventBus.post: " + call.owner);
                    }
                    final TypeInsnNode allocation = allocationFor(call);
                    final AbstractInsnNode duplicate = nextInstruction(allocation);
                    if (duplicate == null || duplicate.getOpcode() != Opcodes.DUP) {
                        throw new IllegalStateException("Unexpected living-render event allocation: " + call.owner);
                    }
                    for (AbstractInsnNode part = allocation.getNext(); part != post; part = part.getNext()) {
                        if (part instanceof FrameNode) {
                            throw new IllegalStateException("Living-render event arguments contain a stack-map boundary: " + call.owner);
                        }
                    }
                    method.instructions.remove(allocation);
                    method.instructions.remove(duplicate);
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.owner = HOOK;
                    call.name = hook;
                    call.desc = "(L" + BUS + ";" + call.desc.substring(1, call.desc.length() - 1) + "Z";
                    call.itf = false;
                    method.instructions.remove(post);
                    replaced++;
                }
            }
            if (existing + replaced != 4) {
                throw new IllegalStateException("Unexpected living-render event call count: " + (existing + replaced));
            }
            if (replaced == 0) return bytes;
            final ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            return writer.toByteArray();
        } catch (RuntimeException failure) {
            LOGGER.error("Failed to transform living-render events in {}", transformedName, failure);
            throw failure;
        }
    }

    private static String hookFor(String owner) {
        if (!owner.startsWith(EVENT)) return null;
        return switch (owner.substring(EVENT.length())) {
            case "Pre" -> "pre";
            case "Post" -> "post";
            case "Specials$Pre" -> "specialsPre";
            case "Specials$Post" -> "specialsPost";
            default -> null;
        };
    }

    private static void validateArguments(MethodInsnNode constructor, String hook) {
        final Type[] arguments = Type.getArgumentTypes(constructor.desc);
        final boolean partialTicks = arguments.length == 6 && arguments[2].equals(Type.FLOAT_TYPE)
            && ("pre".equals(hook) || "post".equals(hook));
        final int coordinates = partialTicks ? 3 : 2;
        if ((!partialTicks && arguments.length != 5) || arguments[0].getSort() != Type.OBJECT
            || arguments[1].getSort() != Type.OBJECT || !arguments[coordinates].equals(Type.DOUBLE_TYPE)
            || !arguments[coordinates + 1].equals(Type.DOUBLE_TYPE) || !arguments[coordinates + 2].equals(Type.DOUBLE_TYPE)) {
            throw new IllegalStateException("Unexpected living-render event constructor: " + constructor.owner + constructor.desc);
        }
    }

    private static TypeInsnNode allocationFor(MethodInsnNode constructor) {
        for (AbstractInsnNode part = constructor.getPrevious(); part != null; part = part.getPrevious()) {
            if (part instanceof TypeInsnNode allocation && allocation.getOpcode() == Opcodes.NEW
                && constructor.owner.equals(allocation.desc)) return allocation;
        }
        throw new IllegalStateException("Missing living-render event allocation: " + constructor.owner);
    }

    private static AbstractInsnNode nextInstruction(AbstractInsnNode instruction) {
        do {
            instruction = instruction.getNext();
        } while (instruction != null && instruction.getOpcode() < 0);
        return instruction;
    }
}

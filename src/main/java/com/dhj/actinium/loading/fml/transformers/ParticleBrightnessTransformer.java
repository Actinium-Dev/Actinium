package com.dhj.actinium.loading.fml.transformers;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Inlines the lone particle light wrapper after MixinExtras has composed all operations. */
public final class ParticleBrightnessTransformer {
    public static final String TARGET = "net.minecraft.client.particle.Particle";
    private static final String WORLD = "net/minecraft/world/World";
    private static final String BLOCK_POS = "net/minecraft/util/math/BlockPos";
    private static final String POSITION = "L" + BLOCK_POS + ";";
    private static final String RENDER_DATA = "com/dhj/actinium/mixinterface/features/iris/ParticleRenderData";
    private static final String EXTRAS = "com/llamalad7/mixinextras/injector/wrapoperation/";
    private static final String OPERATION = "L" + EXTRAS + "Operation;";
    private static final String CALL = "([Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String BRIDGE = "([Ljava/lang/Object;)Ljava/lang/Integer;";
    private static final String INTEGER = "java/lang/Integer";
    private static final String MERGE = "(Lnet/minecraft/world/IBlockAccess;" + POSITION + "I)I";
    private static final String WRAPPER = "(L" + WORLD + ";" + POSITION + "I" + OPERATION + ")I";
    private static final String LIGHTS = "com/dhj/actinium/render/dynamiclights/DynamicLights";

    private ParticleBrightnessTransformer() {}

    /** Only the explicit Outlands phase is guaranteed to see the completed MixinExtras chain. */
    public static byte[] transform(byte[] bytes) {
        if (bytes == null) return null;
        var reader = new ClassReader(bytes);
        if (!TARGET.equals(reader.getClassName().replace('/', '.'))) return bytes;
        var particle = new ClassNode();
        reader.accept(particle, 0);
        for (MethodNode method : particle.methods) {
            if (!"(F)I".equals(method.desc)
                    || !("getBrightnessForRender".equals(method.name) || "func_189214_a".equals(method.name))) continue;
            for (AbstractInsnNode instruction : method.instructions) {
                if (!(instruction instanceof MethodInsnNode wrapper)
                        || (wrapper.getOpcode() != Opcodes.INVOKEVIRTUAL && wrapper.getOpcode() != Opcodes.INVOKESPECIAL)
                        || !particle.name.equals(wrapper.owner) || !wrapper.name.endsWith("$actinium$mergeParticleBrightness")
                        || !WRAPPER.equals(wrapper.desc)) continue;
                if (!inline(particle, method, wrapper)) return bytes;
                reusePosition(particle, method);
                var writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
                particle.accept(writer);
                return writer.toByteArray();
            }
        }
        return bytes;
    }

    /** Only replace the unmodified allocation feeding the vanilla loaded check. */
    private static void reusePosition(ClassNode particle, MethodNode method) {
        if (!particle.interfaces.contains(RENDER_DATA) || !method.tryCatchBlocks.isEmpty()) return;
        AbstractInsnNode start = executable(method.instructions.getFirst());
        if (!(start instanceof TypeInsnNode allocation) || allocation.getOpcode() != Opcodes.NEW
                || !BLOCK_POS.equals(allocation.desc)) return;
        AbstractInsnNode dup = allocation.getNext();
        if (dup == null || dup.getOpcode() != Opcodes.DUP) return;
        AbstractInsnNode next = afterCoordinate(dup.getNext(), particle.name, "posX", "field_187126_f");
        next = afterCoordinate(next, particle.name, "posY", "field_187127_g");
        next = afterCoordinate(next, particle.name, "posZ", "field_187128_h");
        if (!(next instanceof MethodInsnNode constructor) || constructor.getOpcode() != Opcodes.INVOKESPECIAL
                || !BLOCK_POS.equals(constructor.owner) || !"<init>".equals(constructor.name)
                || !"(DDD)V".equals(constructor.desc)
                || !(constructor.getNext() instanceof VarInsnNode store) || store.getOpcode() != Opcodes.ASTORE
                || !(executable(store.getNext()) instanceof VarInsnNode self) || self.getOpcode() != Opcodes.ALOAD || self.var != 0
                || !(self.getNext() instanceof FieldInsnNode world) || world.getOpcode() != Opcodes.GETFIELD
                || !particle.name.equals(world.owner) || !("L" + WORLD + ";").equals(world.desc)
                || !("world".equals(world.name) || "field_187122_b".equals(world.name))
                || !(world.getNext() instanceof VarInsnNode pos) || pos.getOpcode() != Opcodes.ALOAD || pos.var != store.var
                || !(pos.getNext() instanceof MethodInsnNode loaded) || loaded.getOpcode() != Opcodes.INVOKEVIRTUAL
                || !WORLD.equals(loaded.owner) || !("(" + POSITION + ")Z").equals(loaded.desc)
                || !("isBlockLoaded".equals(loaded.name) || "func_175667_e".equals(loaded.name))) return;

        method.instructions.set(allocation, new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.remove(dup);
        method.instructions.set(constructor, new MethodInsnNode(Opcodes.INVOKEINTERFACE,
                RENDER_DATA, "actinium$lightPosition", "(DDD)" + POSITION, true));
    }

    private static AbstractInsnNode executable(AbstractInsnNode instruction) {
        while (instruction != null && instruction.getOpcode() < 0) instruction = instruction.getNext();
        return instruction;
    }

    private static AbstractInsnNode afterCoordinate(AbstractInsnNode instruction, String owner, String name, String srg) {
        if (!(instruction instanceof VarInsnNode self) || self.getOpcode() != Opcodes.ALOAD || self.var != 0
                || !(self.getNext() instanceof FieldInsnNode field) || field.getOpcode() != Opcodes.GETFIELD
                || !owner.equals(field.owner) || !"D".equals(field.desc)
                || !(name.equals(field.name) || srg.equals(field.name))) return null;
        return field.getNext();
    }

    private static boolean inline(ClassNode particle, MethodNode method, MethodInsnNode wrapper) {
        // An outer wrapper moves our call into its bridge. An inner wrapper binds its operation to the lambda.
        if (!(wrapper.getPrevious() instanceof InvokeDynamicInsnNode factory) || !("()" + OPERATION).equals(factory.desc)
                || !"call".equals(factory.name) || !"java/lang/invoke/LambdaMetafactory".equals(factory.bsm.getOwner())
                || !"metafactory".equals(factory.bsm.getName())
                || factory.bsmArgs.length != 3 || !(factory.bsmArgs[1] instanceof Handle bridge)
                || bridge.getTag() != Opcodes.H_INVOKESTATIC || !particle.name.equals(bridge.getOwner())
                || !bridge.getName().startsWith("mixinextras$bridge$") || !BRIDGE.equals(bridge.getDesc())
                || !Type.getMethodType(CALL).equals(factory.bsmArgs[0]) || !Type.getMethodType(BRIDGE).equals(factory.bsmArgs[2])
                || !matchesHandler(new Body(particle, wrapper.name, WRAPPER, false))) return false;
        MethodInsnNode sample = directSample(new Body(particle, bridge.getName(), BRIDGE, true));
        if (sample == null || !(factory.getPrevious() instanceof VarInsnNode minimum) || minimum.getOpcode() != Opcodes.ILOAD
                || !(minimum.getPrevious() instanceof VarInsnNode position) || position.getOpcode() != Opcodes.ALOAD
                || !(position.getPrevious() instanceof VarInsnNode world) || world.getOpcode() != Opcodes.ALOAD
                || !(world.getPrevious() instanceof VarInsnNode receiver) || receiver.getOpcode() != Opcodes.ALOAD
                || receiver.var != 0) return false;

        // Preserve the actual receiver and position across the world call, including reentrant lighting queries.
        method.instructions.remove(receiver);
        method.instructions.insertBefore(minimum, new InsnNode(Opcodes.DUP2));
        method.instructions.set(factory, sample.clone(null));
        method.instructions.set(wrapper, new MethodInsnNode(Opcodes.INVOKESTATIC, LIGHTS, "merge", MERGE, false));
        return true;
    }

    private static boolean matchesHandler(Body body) {
        if (!body.load(Opcodes.ALOAD, 1) || !body.load(Opcodes.ALOAD, 2) || !body.load(Opcodes.ALOAD, 4)
                || !body.op(Opcodes.ICONST_3) || !body.type(Opcodes.ANEWARRAY, "java/lang/Object")) return false;
        for (int i = 0; i < 3; i++) {
            if (!body.op(Opcodes.DUP) || !body.op(Opcodes.ICONST_0 + i)
                    || !body.load(i == 2 ? Opcodes.ILOAD : Opcodes.ALOAD, i + 1)
                    || (i == 2 && !body.box()) || !body.op(Opcodes.AASTORE)) return false;
        }
        return body.call(Opcodes.INVOKEINTERFACE, EXTRAS + "Operation", "call", CALL)
                && body.type(Opcodes.CHECKCAST, INTEGER) && body.unbox()
                && body.call(Opcodes.INVOKESTATIC, LIGHTS, "merge", MERGE)
                && body.op(Opcodes.IRETURN) && body.next() == null;
    }

    private static MethodInsnNode directSample(Body body) {
        if (!body.load(Opcodes.ALOAD, 0) || !body.push(3) || !(body.next() instanceof LdcInsnNode types)
                || !(types.cst instanceof String)
                || !body.call(Opcodes.INVOKESTATIC, EXTRAS + "WrapOperationRuntime",
                        "checkArgumentCount", "([Ljava/lang/Object;ILjava/lang/String;)V")
                || !body.load(Opcodes.ALOAD, 0)) return null;
        String[] casts = {WORLD, "net/minecraft/util/math/BlockPos", INTEGER};
        for (int i = 0; i < casts.length; i++) {
            if (!body.op(Opcodes.DUP) || !body.push(i) || !body.op(Opcodes.AALOAD)
                    || !body.type(Opcodes.CHECKCAST, casts[i]) || (i == 2 && !body.unbox())
                    || !body.op(Opcodes.SWAP)) return null;
        }
        if (!body.op(Opcodes.POP) || !(body.next() instanceof MethodInsnNode sample)
                || sample.getOpcode() != Opcodes.INVOKEVIRTUAL || !WORLD.equals(sample.owner)
                || !("getCombinedLight".equals(sample.name) || "func_175626_b".equals(sample.name))
                || !("(" + POSITION + "I)I").equals(sample.desc)
                || !body.box() || !body.op(Opcodes.ARETURN) || body.next() != null) return null;
        return sample;
    }

    /** Reject any additional executable instruction in either method the inline path would bypass. */
    private static final class Body {
        private AbstractInsnNode current;

        Body(ClassNode owner, String name, String descriptor, boolean isStatic) {
            for (MethodNode method : owner.methods) {
                if (name.equals(method.name) && descriptor.equals(method.desc) && method.tryCatchBlocks.isEmpty()
                        && (method.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNCHRONIZED)) == Opcodes.ACC_PRIVATE
                        && ((method.access & Opcodes.ACC_STATIC) != 0) == isStatic) {
                    current = method.instructions.getFirst();
                    break;
                }
            }
        }

        AbstractInsnNode next() {
            current = executable(current);
            AbstractInsnNode result = current;
            if (current != null) current = current.getNext();
            return result;
        }

        boolean op(int opcode) {
            AbstractInsnNode instruction = next();
            return instruction != null && instruction.getOpcode() == opcode;
        }

        boolean load(int opcode, int slot) {
            return next() instanceof VarInsnNode var && var.getOpcode() == opcode && var.var == slot;
        }

        boolean type(int opcode, String name) {
            return next() instanceof TypeInsnNode type && type.getOpcode() == opcode && name.equals(type.desc);
        }

        boolean push(int value) {
            return next() instanceof IntInsnNode push && push.getOpcode() == Opcodes.BIPUSH && push.operand == value;
        }

        boolean call(int opcode, String owner, String name, String desc) {
            return next() instanceof MethodInsnNode call && call.getOpcode() == opcode && owner.equals(call.owner)
                    && name.equals(call.name) && desc.equals(call.desc);
        }

        boolean unbox() {
            return call(Opcodes.INVOKEVIRTUAL, INTEGER, "intValue", "()I");
        }

        boolean box() {
            return call(Opcodes.INVOKESTATIC, INTEGER, "valueOf", "(I)Ljava/lang/Integer;");
        }
    }
}

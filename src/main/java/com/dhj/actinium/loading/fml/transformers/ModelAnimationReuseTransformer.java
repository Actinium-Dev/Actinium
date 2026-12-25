package com.dhj.actinium.loading.fml.transformers;

import com.dhj.actinium.render.model.VanillaModelAnimationTargets;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import zone.rong.mixinbooter.service.ModDiscoverer;

import java.util.function.BooleanSupplier;

/** Routes vanilla render-time animation calls through the prepared-angle scope. */
public final class ModelAnimationReuseTransformer implements ExplicitClassTransformer {
    private static final Logger LOGGER = LogManager.getLogger("Actinium");
    private static final String HOOK = "com/dhj/actinium/render/model/PreparedModelAnimation";
    private static final String MODEL = "net/minecraft/client/model/ModelBase";
    private static final String MODEL_BIPED = "net.minecraft.client.model.ModelBiped";
    private static final String RENDER_DESCRIPTOR = "(Lnet/minecraft/entity/Entity;FFFFFF)V";
    private static final String ANGLES_DESCRIPTOR = "(FFFFFFLnet/minecraft/entity/Entity;)V";
    private static final String HOOK_DESCRIPTOR = "(L" + MODEL + ";FFFFFFLnet/minecraft/entity/Entity;)V";
    private final BooleanSupplier aquaAcrobaticsPresent;

    public ModelAnimationReuseTransformer() {
        this(() -> ModDiscoverer.isModPresent("aquaacrobatics"));
    }

    ModelAnimationReuseTransformer(BooleanSupplier aquaAcrobaticsPresent) {
        this.aquaAcrobaticsPresent = aquaAcrobaticsPresent;
    }

    @Override
    public byte[] transform(byte[] bytes) {
        final String name = new ClassReader(bytes).getClassName().replace('/', '.');
        return transform(name, name, bytes);
    }

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        final boolean modelClass = isModelClass(name);
        final boolean transformedModelClass = isModelClass(transformedName);
        if (bytes == null || (!modelClass && !transformedModelClass)) {
            return bytes;
        }
        if (!(modelClass && VanillaModelAnimationTargets.contains(name))
            && !(transformedModelClass && VanillaModelAnimationTargets.contains(transformedName))) {
            return bytes;
        }
        // Aqua Acrobatics redirects the original angle call to adjust swimming head pitch.
        if ((MODEL_BIPED.equals(name) || MODEL_BIPED.equals(transformedName))
            && aquaAcrobaticsPresent.getAsBoolean()) {
            return bytes;
        }
        try {
            final ClassReader reader = new ClassReader(bytes);
            final ClassNode node = new ClassNode();
            reader.accept(node, 0);
            boolean changed = false;
            for (MethodNode method : node.methods) {
                if (!RENDER_DESCRIPTOR.equals(method.desc)
                    || !("render".equals(method.name) || "func_78088_a".equals(method.name))) {
                    continue;
                }
                for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null;
                     instruction = instruction.getNext()) {
                    if (instruction instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKEVIRTUAL
                        && call.owner.startsWith("net/minecraft/client/model/Model")
                        && ANGLES_DESCRIPTOR.equals(call.desc)
                        && ("setRotationAngles".equals(call.name) || "func_78087_a".equals(call.name))) {
                        call.setOpcode(Opcodes.INVOKESTATIC);
                        call.owner = HOOK;
                        call.name = "apply";
                        call.desc = HOOK_DESCRIPTOR;
                        call.itf = false;
                        changed = true;
                    }
                }
            }
            if (!changed) {
                return bytes;
            }
            final ClassWriter writer = new ClassWriter(reader, 0);
            node.accept(writer);
            return writer.toByteArray();
        } catch (RuntimeException failure) {
            LOGGER.error("Failed to transform vanilla model animation in {}", transformedName, failure);
            throw failure;
        }
    }

    private static boolean isModelClass(String name) {
        return name != null && name.startsWith("net.minecraft.client.model.Model");
    }
}

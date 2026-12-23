package com.dhj.actinium.mixins;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

/** Obfuscated names are recycled between DragonCore versions. Never initialize a target to identify it. */
public final class DragonCoreMixinConfigPlugin implements IMixinConfigPlugin {
    @Override
    public boolean shouldApplyMixin(String target, String mixin) {
        try {
            ClassNode node = MixinService.getService().getBytecodeProvider().getClassNode(target, false);
            return supports(node, mixin);
        } catch (ClassNotFoundException | IOException | LinkageError unavailable) {
            LogManager.getLogger("Actinium").debug("Cannot inspect DragonCore target {} for {}", target, mixin, unavailable);
            return false;
        }
    }

    static boolean supports(ClassNode node, String mixin) {
        if (node == null) return false;
        for (MethodNode method : node.methods) {
            if (mixin.endsWith(".MixinDragonCoreEntityPreview")
                && method.name.equals("drawEntityOnScreen")
                && method.desc.equals("(IIIDDLnet/minecraft/entity/EntityLivingBase;)V")) return true;
            if (!mixin.endsWith(".MixinDragonCoreFontRenderer")
                || !"net/minecraft/client/gui/FontRenderer".equals(node.superName)
                || !method.desc.equals("(Ljava/lang/String;Z)V")
                || !(method.name.equals("func_78255_a") || method.name.equals("renderStringAtPos"))) continue;
            int glyphs = 0, textures = 0, icons = 0;
            for (AbstractInsnNode instruction : method.instructions) {
                if (!(instruction instanceof MethodInsnNode call)) continue;
                if (call.owner.equals(node.name) && call.desc.equals("(CZ)F")
                    && (call.name.equals("func_181559_a") || call.name.equals("renderChar"))) glyphs++;
                if (!call.name.equals("ALLATORIxDEMO")) continue;
                if (call.owner.equals("eos/moe/dragoncore/gw") && call.desc.equals("(Ljava/lang/String;)V")) textures++;
                if (call.owner.equals("eos/moe/dragoncore/io") && call.desc.equals("(FFFFFFFF)V")) icons++;
            }
            return glyphs == 2 && textures == 2 && icons == 2;
        }
        return false;
    }

    @Override public void onLoad(String pkg) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> mine, Set<String> others) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}

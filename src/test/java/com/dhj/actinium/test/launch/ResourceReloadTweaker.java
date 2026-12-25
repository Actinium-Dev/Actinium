package com.dhj.actinium.test.launch;

import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.spongepowered.asm.launch.MixinTweaker;

import java.util.Map;

public class ResourceReloadTweaker extends MixinTweaker {
    public static final class Mesh extends ResourceReloadTweaker {
        @Override public String getLaunchTarget() {
            return "com.dhj.actinium.resourcepack.ctm.MissingSpriteMeshProbe";
        }
    }

    static {
        FMLLaunchHandler.setSide(Side.CLIENT);
        Launch.blackboard.put("forgeLaunchArgs", Map.of());
    }

    public ResourceReloadTweaker() {
        Launch.classLoader.registerTransformer(LegacyResourcePackTransformer.class.getName());
        MixinExtrasBootstrap.init();
    }

    @Override public String getLaunchTarget() {
        return "com.dhj.actinium.resourcepack.ctm.ResourceReloadProbe";
    }
}

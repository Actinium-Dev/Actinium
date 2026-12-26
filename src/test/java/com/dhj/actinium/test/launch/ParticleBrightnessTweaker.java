package com.dhj.actinium.test.launch;

import com.dhj.actinium.loading.fml.transformers.ParticleBrightnessTransformer;
import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.spongepowered.asm.launch.MixinTweaker;
import top.outlands.foundation.TransformerDelegate;

import java.util.Map;

public final class ParticleBrightnessTweaker extends MixinTweaker {
    static {
        FMLLaunchHandler.setSide(Side.CLIENT);
        Launch.blackboard.put("forgeLaunchArgs", Map.of());
    }

    public ParticleBrightnessTweaker() {
        MixinExtrasBootstrap.init();
        TransformerDelegate.registerExplicitTransformer(bytes -> {
            byte[] result = ParticleBrightnessTransformer.transform(bytes);
            Launch.blackboard.put("particleLightInlined", result != bytes);
            return result;
        }, ParticleBrightnessTransformer.TARGET);
    }

    @Override public String getLaunchTarget() {
        return "com.dhj.actinium.render.dynamiclights.ParticleBrightnessProbe";
    }
}

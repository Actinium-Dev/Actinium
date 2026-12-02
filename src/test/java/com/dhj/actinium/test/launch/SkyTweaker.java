package com.dhj.actinium.test.launch;

import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.spongepowered.asm.launch.MixinTweaker;

import java.util.Map;

/** Initializes the same Mixin environment that applies the production sky hooks. */
public final class SkyTweaker extends MixinTweaker {
    static {
        FMLLaunchHandler.setSide(Side.CLIENT);
        Launch.blackboard.put("forgeLaunchArgs", Map.of());
    }

    public SkyTweaker() {
        MixinExtrasBootstrap.init();
    }

    @Override
    public String getLaunchTarget() {
        return "com.dhj.actinium.test.sky.SkyMixinProbe";
    }
}

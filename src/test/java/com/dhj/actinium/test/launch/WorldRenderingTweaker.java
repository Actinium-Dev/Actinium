package com.dhj.actinium.test.launch;

import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.spongepowered.asm.launch.MixinTweaker;

import java.util.Map;

/** Starts the client Mixin environment for the world rendering probe. */
public final class WorldRenderingTweaker extends MixinTweaker {
    static {
        FMLLaunchHandler.setSide(Side.CLIENT);
        Launch.blackboard.put("forgeLaunchArgs", Map.of());
    }

    public WorldRenderingTweaker() {
        MixinExtrasBootstrap.init();
    }

    @Override
    public String getLaunchTarget() {
        return "com.dhj.actinium.test.world.WorldRenderingMixinProbe";
    }
}

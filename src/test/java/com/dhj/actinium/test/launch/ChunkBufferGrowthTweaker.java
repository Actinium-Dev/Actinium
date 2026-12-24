package com.dhj.actinium.test.launch;

import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.spongepowered.asm.launch.MixinTweaker;

import java.util.Map;

/** Load the production vertex and buffer mixins before constructing either kind of buffer. */
public final class ChunkBufferGrowthTweaker extends MixinTweaker {
    static {
        FMLLaunchHandler.setSide(Side.CLIENT);
        Launch.blackboard.put("forgeLaunchArgs", Map.of());
    }

    public ChunkBufferGrowthTweaker() {
        MixinExtrasBootstrap.init();
    }

    @Override
    public String getLaunchTarget() {
        return "com.dhj.actinium.render.terrain.compile.ChunkBufferGrowthTest";
    }
}

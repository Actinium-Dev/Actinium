package com.dhj.actinium.test.launch;

import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.spongepowered.asm.launch.MixinTweaker;

import java.util.Map;

/** Loads the optional recovery Mixin before the first worker buffer is constructed. */
public final class ChunkBufferRecoveryTweaker extends MixinTweaker {
    static {
        FMLLaunchHandler.setSide(Side.CLIENT);
        Launch.blackboard.put("forgeLaunchArgs", Map.of());
    }

    @Override
    public String getLaunchTarget() {
        return "com.dhj.actinium.render.terrain.compile.ChunkBufferRecoveryTest";
    }
}

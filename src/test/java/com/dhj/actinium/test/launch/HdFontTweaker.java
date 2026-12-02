package com.dhj.actinium.test.launch;

import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.spongepowered.asm.launch.MixinTweaker;

import java.util.Map;

/** Loads the production font mixins before the font probe references Minecraft. */
public final class HdFontTweaker extends MixinTweaker {
    static {
        FMLLaunchHandler.setSide(Side.CLIENT);
        Launch.blackboard.put("forgeLaunchArgs", Map.of());
    }

    public HdFontTweaker() {
        MixinExtrasBootstrap.init();
    }

    @Override
    public String getLaunchTarget() {
        return "com.dhj.actinium.test.font.HdFontProbe";
    }
}

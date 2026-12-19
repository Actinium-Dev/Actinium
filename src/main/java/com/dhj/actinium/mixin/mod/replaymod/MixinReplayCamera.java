package com.dhj.actinium.mixin.mod.replaymod;

import com.dhj.actinium.compat.replaymod.ReplayCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "com.replaymod.replay.camera.CameraEntity", remap = false)
public abstract class MixinReplayCamera implements ReplayCapture.Camera {}

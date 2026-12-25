package com.dhj.actinium.test.ctm.fixture;

import com.gtnewhorizon.gtnhlib.compat.Mods;
import net.minecraftforge.fml.common.Loader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Use the Forge test harness's mod list, not uninitialized optional dependencies on the test classpath. */
@Mixin(value = Mods.class, remap = false)
abstract class MeshModPresence {
    @Redirect(method = "isModPresent",
            at = @At(value = "INVOKE", target = "Lzone/rong/mixinbooter/service/ModDiscoverer;isModPresent(Ljava/lang/String;)Z"),
            allow = 1)
    private static boolean loadedInHarness(String mod) {
        return Loader.isModLoaded(mod);
    }
}

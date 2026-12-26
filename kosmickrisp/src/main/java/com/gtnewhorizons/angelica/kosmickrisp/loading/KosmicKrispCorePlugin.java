package com.gtnewhorizons.angelica.kosmickrisp.loading;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

import java.util.Map;

/** Exposes the Vulkan loader and its ICD to Forge before SDL creates the device. */
@IFMLLoadingPlugin.Name("Actinium KosmicKrisp")
@IFMLLoadingPlugin.MCVersion("1.12.2")
public class KosmicKrispCorePlugin implements IFMLLoadingPlugin {

    @Override
    public String[] getASMTransformerClass() {
        return null;
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {
    }

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}

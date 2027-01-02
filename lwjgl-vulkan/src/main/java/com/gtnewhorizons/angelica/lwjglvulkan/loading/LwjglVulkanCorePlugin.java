package com.gtnewhorizons.angelica.lwjglvulkan.loading;

import java.util.Map;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

/** Lets Forge expose the Vulkan bindings to the launch class loader before renderer selection. */
@IFMLLoadingPlugin.Name("Actinium LWJGL Vulkan")
@IFMLLoadingPlugin.MCVersion("1.12.2")
public final class LwjglVulkanCorePlugin implements IFMLLoadingPlugin {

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

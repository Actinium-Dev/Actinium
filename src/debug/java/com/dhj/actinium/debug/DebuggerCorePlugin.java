package com.dhj.actinium.debug;

import java.util.List;
import java.util.Map;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import org.jetbrains.annotations.Nullable;
import zone.rong.mixinbooter.IEarlyMixinLoader;

@IFMLLoadingPlugin.Name("Actinium Debugger")
@IFMLLoadingPlugin.MCVersion("1.12.2")
public final class DebuggerCorePlugin implements IFMLLoadingPlugin, IEarlyMixinLoader {
    @Override
    public @Nullable String[] getASMTransformerClass() { return null; }

    @Override
    public @Nullable String getModContainerClass() { return null; }

    @Override
    public @Nullable String getSetupClass() { return null; }

    @Override
    public void injectData(Map<String, Object> data) {
        DebugEntrypoint.markCorePluginLoaded();
        DebuggerExtensionImpl.initializeEarly();
    }

    @Override
    public @Nullable String getAccessTransformerClass() { return null; }

    @Override
    public List<String> getMixinConfigs() { return List.of("mixins.actinium.debug.json"); }
}

package net.coderbot.iris.gui.screen;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;

public final class ShaderPackApplyLogic {

    private ShaderPackApplyLogic() {
    }

    public static boolean canToggleShaders(boolean shadersEnabled, boolean hasShaderPacks) {
        return shadersEnabled || hasShaderPacks;
    }

    /** When enabling shaders, currentPackLoaded refers to the requested pack. */
    public static boolean shouldReloadOnApply(@Nullable String packName, @Nullable String previousPackName,
                                              boolean enabled, boolean previouslyEnabled,
                                              boolean optionQueueEmpty, boolean resetPending,
                                              boolean currentPackLoaded, boolean fallbackActive) {
        return !Objects.equals(packName, previousPackName) || enabled != previouslyEnabled
            || !optionQueueEmpty || resetPending || enabled != currentPackLoaded || fallbackActive;
    }
}

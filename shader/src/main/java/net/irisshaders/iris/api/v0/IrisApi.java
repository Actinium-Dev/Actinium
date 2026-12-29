package net.irisshaders.iris.api.v0;

import net.coderbot.iris.apiimpl.IrisApiV0Impl;

/** Client shader state and integration hooks for Minecraft 1.12.2 mods. */
public interface IrisApi {
    /** Returns the active client implementation. */
    static IrisApi getInstance() {
        return IrisApiV0Impl.INSTANCE;
    }

    /** Returns the supported revision of the v0 API. */
    int getMinorApiRevision();

    /** Reports whether the current pipeline uses a shader pack. */
    boolean isShaderPackInUse();

    /** Reports whether geometry is being drawn into a shadow map. */
    boolean isRenderingShadowPass();

    /** Creates the shader selection screen with a GuiScreen parent, or null for no parent. */
    Object openMainIrisScreenObj(Object parent);

    /** Returns the translation key for the shader pack button. */
    String getMainScreenLanguageKey();

    /** Returns persistent shader settings. */
    IrisApiConfig getConfig();
}

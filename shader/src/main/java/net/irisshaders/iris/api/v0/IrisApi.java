package net.irisshaders.iris.api.v0;

import net.coderbot.iris.apiimpl.IrisApiV0Impl;
import net.coderbot.iris.layer.RenderLayer;

import java.nio.ByteBuffer;
import java.util.function.IntFunction;

/** Client shader state and integration hooks for Minecraft 1.12.2 mods. */
public interface IrisApi {
    /** Returns the active client implementation. */
    static IrisApi getInstance() {
        return IrisApiV0Impl.INSTANCE;
    }

    /** Returns the supported revision of the v0 API. */
    int getMinorApiRevision();

    /** Returns whether packs can run on more than one graphics backend. */
    boolean supportsMultiBackend();

    /** Reports whether the current shader pass uses reversed depth. */
    boolean isReverseZDuringShaders();

    /** Returns the current pack's sun path rotation in degrees, or zero without an active pack. */
    float getSunPathRotation();

    /** Reports whether the current pipeline uses a shader pack. */
    boolean isShaderPackInUse();

    /** Reports whether geometry is being drawn into a shadow map. */
    boolean isRenderingShadowPass();

    /** Assigns the main program once for geometry submitted via {@link RenderLayer#draw}. */
    void assignPipeline(RenderLayer layer, IrisProgram program);

    /** Assigns the shadow program independently of the main pass. */
    void assignPipelineShadow(RenderLayer layer, IrisShadowProgram program);

    /**
     * Registers a renderer for every shadow pass, in registration order.
     * Registrations made during a callback take effect on the next pass.
     *
     * @param callback shadow geometry submitted after the opaque terrain group
     * @since API v0.4
     */
    void registerShadowRenderCallback(IrisShadowRenderCallback callback);

    /** Creates the shader selection screen with a GuiScreen parent, or null for no parent. */
    Object openMainIrisScreenObj(Object parent);

    /** Returns the translation key for the shader pack button. */
    String getMainScreenLanguageKey();

    /** Returns persistent shader settings. */
    IrisApiConfig getConfig();

    /** Requests storage for up to maxQuadCount glyphs from a provider accepting a byte count. */
    IrisTextVertexSink createTextVertexSink(int maxQuadCount, IntFunction<ByteBuffer> bufferProvider);
}

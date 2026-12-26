package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.GraphicsBindingMap;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.prewarm.StageStore;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.spirv.transform.UscaledRetype;
import org.lwjgl.opengl.GL20;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readInts;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeInts;

final class SdlStageStore extends StageStore<GraphicsBindingMap> {

    private static final int FORMAT_VERSION = 5;

    SdlStageStore(TransformOptions options) {
        super("sdl", FORMAT_VERSION, options);
    }

    @Override
    public boolean positionChain(int glShaderType) {
        return positionChain(SDLGPUGate.device(), glShaderType);
    }

    boolean positionChain(Device device, int glShaderType) {
        return super.positionChain(glShaderType) && device.isVulkan();
    }

    ShaderDiskCache.Key variantKey(String vertexSource, List<UscaledRetype.Attrib> attribs, boolean positionChain) {
        final var key = compiled("vertex-variant", vertexSource, GL20.GL_VERTEX_SHADER).b(positionChain).i(attribs.size());
        for (UscaledRetype.Attrib a : attribs) {
            key.str(a.name()).i(a.location()).i(a.declVecSize()).i(a.boundVecSize()).b(a.signed());
        }
        return key;
    }

    PrewarmCache.Stage<GraphicsBindingMap> loadVariant(ShaderDiskCache.Key key) {
        return super.load(key, GL20.GL_VERTEX_SHADER);
    }

    @Override
    public PrewarmCache.Stage<GraphicsBindingMap> load(ShaderDiskCache.Key key, int glShaderType) {
        final PrewarmCache.Stage<GraphicsBindingMap> stage = super.load(key, glShaderType);
        if (stage != null && !stage.reflection().extraUniformNames().isEmpty()) {
            ShaderManager.warnSeparateSampler(glShaderType == GL20.GL_VERTEX_SHADER ? "vertex" : "fragment");
        }
        return stage;
    }

    @Override
    protected void writeBindings(DataOutputStream out, GraphicsBindingMap bindingMap) throws IOException {
        writeInts(out, bindingMap.roStorageTextureGlSlots());
        writeInts(out, bindingMap.rwStorageTextureGlSlots());
        writeInts(out, bindingMap.roSsboGlSlots());
    }

    @Override
    protected GraphicsBindingMap readBindings(ByteBuffer in) {
        return new GraphicsBindingMap(readInts(in), readInts(in), readInts(in));
    }
}

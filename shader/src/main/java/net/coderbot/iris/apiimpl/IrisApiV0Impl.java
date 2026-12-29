package net.coderbot.iris.apiimpl;

import net.coderbot.iris.Iris;
import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.coderbot.iris.pipeline.FixedFunctionWorldRenderingPipeline;
import net.coderbot.iris.pipeline.PipelineManager;
import net.coderbot.iris.pipeline.ShadowRenderCallbacks;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shadows.ShadowRenderingState;
import net.coderbot.iris.vertices.IrisTextVertexSinkImpl;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisApiConfig;
import net.irisshaders.iris.api.v0.IrisTextVertexSink;
import net.minecraft.client.gui.GuiScreen;
import net.irisshaders.iris.api.v0.IrisShadowRenderCallback;

import java.nio.ByteBuffer;
import java.util.function.IntFunction;

public class IrisApiV0Impl implements IrisApi {
	public static final IrisApiV0Impl INSTANCE = new IrisApiV0Impl();
	private static final IrisApiV0ConfigImpl CONFIG = new IrisApiV0ConfigImpl();

	/** Registrations survive shader reloads and dimension changes. */
	@Override
	public void registerShadowRenderCallback(IrisShadowRenderCallback callback) {
		ShadowRenderCallbacks.INSTANCE.register(callback);
	}

	@Override
	public int getMinorApiRevision() {
		return 1;
	}

	@Override
    public boolean supportsMultiBackend() {
        return true;
    }

    @Override
    public boolean isReverseZDuringShaders() {
        // OpenGL and SDL GPU both expose forward depth to 1.12.2 shader packs.
        return false;
    }

    @Override
    public float getSunPathRotation() {
        PipelineManager manager = Iris.getPipelineManagerNullable();
        WorldRenderingPipeline pipeline = manager == null ? null : manager.getPipelineNullable();
        return pipeline == null ? 0.0f : pipeline.getSunPathRotation();
    }

    @Override
	public boolean isShaderPackInUse() {
		WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();

		if (pipeline == null) {
			return false;
		}

		return !(pipeline instanceof FixedFunctionWorldRenderingPipeline);
	}

	@Override
	public boolean isRenderingShadowPass() {
		return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
	}

	@Override
	public Object openMainIrisScreenObj(Object parent) {
        return new ShaderPackScreen((GuiScreen) parent);
	}

	@Override
	public String getMainScreenLanguageKey() {
		return "options.iris.shaderPackSelection";
	}

	@Override
	public IrisApiConfig getConfig() {
		return CONFIG;
	}

    @Override
    public IrisTextVertexSink createTextVertexSink(int maxQuadCount, IntFunction<ByteBuffer> bufferProvider) {
        return new IrisTextVertexSinkImpl(maxQuadCount, bufferProvider);
    }
}

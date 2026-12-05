package net.coderbot.iris.pipeline.transform.parameter;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.coderbot.iris.gl.blending.AlphaTest;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.helpers.Tri;
import net.coderbot.iris.pipeline.transform.Patch;
import net.coderbot.iris.shaderpack.texture.TextureStage;

import java.util.Map;

public class ComputeParameters extends TextureStageParameters {
	private final Map<String, InternalTextureFormat> colorImageFormats;

	public ComputeParameters(Patch patch, TextureStage stage, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		this(patch, stage, textureMap, Map.of());
	}

	public ComputeParameters(Patch patch, TextureStage stage, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap,
							 Map<String, InternalTextureFormat> colorImageFormats) {
		super(patch, stage, textureMap);
		this.colorImageFormats = Map.copyOf(colorImageFormats);
	}

	public Map<String, InternalTextureFormat> getColorImageFormats() {
		return colorImageFormats;
	}

	@Override
	public AlphaTest getAlphaTest() {
		return AlphaTest.ALWAYS;
	}

	@Override
	public int hashCode() {
		return 31 * super.hashCode() + colorImageFormats.hashCode();
	}

	@Override
	public boolean equals(Object obj) {
		return super.equals(obj) && colorImageFormats.equals(((ComputeParameters) obj).colorImageFormats);
	}
}

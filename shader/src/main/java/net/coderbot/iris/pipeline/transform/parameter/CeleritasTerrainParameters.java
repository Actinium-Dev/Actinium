package net.coderbot.iris.pipeline.transform.parameter;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.helpers.Tri;
import net.coderbot.iris.pipeline.transform.Patch;
import net.coderbot.iris.shaderpack.texture.TextureStage;

public class CeleritasTerrainParameters extends Parameters {
	public final boolean chunkFade;

	public CeleritasTerrainParameters(Patch patch) {
		this(patch, true);
	}

	public CeleritasTerrainParameters(Patch patch, boolean chunkFade) {
		this(patch, chunkFade, null);
	}

	public CeleritasTerrainParameters(Patch patch, boolean chunkFade,
	                                 Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		super(patch, textureMap);
		this.chunkFade = chunkFade;
	}

	@Override
	public TextureStage getTextureStage() {
		return TextureStage.GBUFFERS_AND_SHADOW;
	}

	@Override
	public int hashCode() {
		return 31 * super.hashCode() + Boolean.hashCode(chunkFade);
	}

	@Override
	public boolean equals(Object other) {
		return super.equals(other) && chunkFade == ((CeleritasTerrainParameters) other).chunkFade;
	}
}

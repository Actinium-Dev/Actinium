package net.coderbot.iris.pipeline.transform.parameter;

import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.helpers.Tri;
import net.coderbot.iris.pipeline.transform.Patch;
import net.coderbot.iris.shaderpack.texture.TextureStage;

public class AttributeParameters extends Parameters {
	public enum LineMode { NONE, PACK, WIDE }

	/** Selects the shader-pack line inputs or the width emulation variant. */
	public final LineMode lineMode;
	public final boolean hasGeometry;
	/** Desktop OpenGL permits evaluation shaders to read the vertex outputs directly. */
	public final boolean hasTessellationControl;
	public final boolean hasTesselation;
	public final InputAvailability inputs;
	/** Each instance layout needs its own transformed vertex inputs. */
	public final Instancing instancing;
	/** Selects a vertex/fragment pair that clips fragments against the enabled planes. */
	public final boolean clipDiscard;

	public AttributeParameters(Patch patch, boolean hasGeometry, InputAvailability inputs) {
		this(patch, hasGeometry, inputs, Instancing.NONE);
	}

	public AttributeParameters(Patch patch, boolean hasGeometry, InputAvailability inputs, Instancing instancing) {
		this(patch, hasGeometry, false, false, inputs, instancing, false, LineMode.NONE);
	}

	public AttributeParameters(Patch patch, boolean hasGeometry, boolean hasTessellationControl, boolean hasTesselation,
	                           InputAvailability inputs, Instancing instancing, boolean clipDiscard, LineMode lineMode) {
		this(patch, hasGeometry, hasTessellationControl, hasTesselation, inputs, instancing, clipDiscard, lineMode, null);
	}

	public AttributeParameters(Patch patch, boolean hasGeometry, boolean hasTessellationControl, boolean hasTesselation,
	                           InputAvailability inputs, Instancing instancing, boolean clipDiscard, LineMode lineMode,
	                           Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		super(patch, textureMap);
		this.hasGeometry = hasGeometry;
		this.hasTessellationControl = hasTessellationControl;
		this.hasTesselation = hasTesselation;
		this.inputs = inputs;
		this.instancing = instancing;
		this.clipDiscard = clipDiscard;
		this.lineMode = lineMode;
	}

	@Override
	public TextureStage getTextureStage() {
		return TextureStage.GBUFFERS_AND_SHADOW;
	}

	@Override
	public int hashCode() {
		final int prime = 31;
		int result = super.hashCode();
		result = prime * result + (hasGeometry ? 1231 : 1237);
		result = prime * result + Boolean.hashCode(hasTessellationControl);
		result = prime * result + (hasTesselation ? 1231 : 1237);
		result = prime * result + instancing.ordinal();
		result = prime * result + Boolean.hashCode(clipDiscard);
		result = prime * result + lineMode.ordinal();
		result = prime * result + ((inputs == null) ? 0 : inputs.hashCode());
		return result;
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (!super.equals(obj))
			return false;
		if (getClass() != obj.getClass())
			return false;
		AttributeParameters other = (AttributeParameters) obj;
		if (hasGeometry != other.hasGeometry)
			return false;
		if (hasTessellationControl != other.hasTessellationControl || hasTesselation != other.hasTesselation)
			return false;
		if (instancing != other.instancing || clipDiscard != other.clipDiscard || lineMode != other.lineMode)
			return false;
		if (inputs == null) {
			if (other.inputs != null)
				return false;
		} else if (!inputs.equals(other.inputs))
			return false;
		return true;
	}
}

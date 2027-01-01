package net.coderbot.iris.gbuffer_overrides.matching;

public class InputAvailability {
	private static final InputAvailability[] COLORED = {
		new InputAvailability(false, false), new InputAvailability(true, false),
		new InputAvailability(false, true), new InputAvailability(true, true)
	};
	/** Only texture and lightmap index the pass table. Sky color is specialized after lookup. */
	public static final int NUM_VALUES = COLORED.length;

	public final boolean texture;
	public final boolean lightmap;
	public final boolean color;

	public InputAvailability(boolean texture, boolean lightmap) {
		this(texture, lightmap, true);
	}

	public InputAvailability(boolean texture, boolean lightmap, boolean color) {
		this.texture = texture;
		this.lightmap = lightmap;
		this.color = color;
	}

	/** Availability of the shared colour input plus these two attributes. */
	public static InputAvailability of(boolean texture, boolean lightmap) {
		return COLORED[(texture ? 1 : 0) | (lightmap ? 2 : 0)];
	}

	public static InputAvailability unpack(int packed) {
		return COLORED[packed & 3];
	}

	public int pack() {
		int packed = 0;

		if (lightmap) {
			packed |= 2;
		}

		if (texture) {
			packed |= 1;
		}

		return packed;
	}

	@Override
	public String toString() {
		return "InputAvailability{" +
			"texture=" + texture +
			", lightmap=" + lightmap +
			", color=" + color +
			'}';
	}

	@Override
	public int hashCode() {
		final int prime = 31;
		int result = 1;
		result = prime * result + (lightmap ? 1231 : 1237);
		result = prime * result + (texture ? 1231 : 1237);
		result = prime * result + (color ? 1231 : 1237);
		return result;
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (obj == null)
			return false;
		if (getClass() != obj.getClass())
			return false;
		InputAvailability other = (InputAvailability) obj;
		if (lightmap != other.lightmap)
			return false;
		if (texture != other.texture)
			return false;
		if (color != other.color)
			return false;
		return true;
	}
}

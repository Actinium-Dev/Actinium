package net.coderbot.iris.postprocess;

import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;

public class BufferFlipper {
	private final IntSet flippedBuffers;

	public BufferFlipper() {
		this.flippedBuffers = new IntOpenHashSet();
	}

	public void flip(int target) {
		if (!flippedBuffers.remove(target)) {
			flippedBuffers.add(target);
		}
	}

	/**
	 * Returns true if this buffer is flipped.
	 * <p>
	 * If this buffer is not flipped, then users should write to the alternate variant and read from the main variant.
	 * <p>
	 * If this buffer is flipped, then users should write to the main variant and read from the alternate variant.
	 */
	public boolean isFlipped(int target) {
		return flippedBuffers.contains(target);
	}

	public IntIterator getFlippedBuffers() {
		return flippedBuffers.iterator();
	}

    public IntSet snapshot() {
        return ReadOnlyIntSets.view(new IntLinkedOpenHashSet(flippedBuffers));
	}
}

// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.util;

import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;

public interface RandomIndexProvider {
	int getRandomIndex(int random);

	interface Factory {
		RandomIndexProvider createIndexProvider(int size);
	}

	class Unweighted implements RandomIndexProvider {
		protected int size;

		public Unweighted(int size) {
			this.size = size;
		}

		@Override
		public int getRandomIndex(int random) {
			return MathUtil.removeSignBit(random) % size;
		}
	}

	class UnweightedFactory implements Factory {
		public static final UnweightedFactory INSTANCE = new UnweightedFactory();

		@Override
		public RandomIndexProvider createIndexProvider(int size) {
			return new Unweighted(size);
		}
	}

	class Weighted implements RandomIndexProvider {
		private final int[] cumulativeWeights;
		private final int weightSum;

		public Weighted(int[] cumulativeWeights, int weightSum) {
			this.cumulativeWeights = cumulativeWeights;
			this.weightSum = Math.max(1, weightSum);
		}

		@Override
		public int getRandomIndex(int random) {
			int target = MathUtil.removeSignBit(random) % weightSum;
			for (int index = 0; index < cumulativeWeights.length; index++) {
				if (target < cumulativeWeights[index]) return index;
			}
			return 0;
		}
	}

	class WeightedFactory implements Factory {
		protected int[] weights;

		public WeightedFactory(int[] weights) {
			this.weights = weights;
		}

		@Override
		public RandomIndexProvider createIndexProvider(int size) {
			int[] cumulativeWeights = new int[size];
			int copiedLength = Math.min(weights.length, size);
			int weightSum = 0;
			for (int i = 0; i < copiedLength; i++) {
				weightSum += weights[i];
				cumulativeWeights[i] = weightSum;
			}
			int averageWeight = copiedLength == 0 ? 0 : weightSum / copiedLength;
			for (int i = copiedLength; i < size; i++) {
				weightSum += averageWeight;
				cumulativeWeights[i] = weightSum;
			}
			if (weightSum <= 0) CtmRuleTypes.LOGGER.warn("Non-positive CTM weight sum {} for {} tiles", weightSum, size);
			return new Weighted(cumulativeWeights, weightSum);
		}
	}
}

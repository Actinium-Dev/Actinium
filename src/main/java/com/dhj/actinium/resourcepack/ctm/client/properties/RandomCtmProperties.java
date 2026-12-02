// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.properties;

import java.util.Properties;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;
import com.dhj.actinium.resourcepack.ctm.client.processor.Symmetry;
import com.dhj.actinium.resourcepack.ctm.client.util.RandomIndexProvider;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

public class RandomCtmProperties extends BaseCtmProperties {
	protected RandomIndexProvider.Factory indexProviderFactory = RandomIndexProvider.UnweightedFactory.INSTANCE;
	protected int randomLoops = 0;
	protected Symmetry symmetry = Symmetry.NONE;
	protected boolean linked = false;

	public RandomCtmProperties(Properties properties, ResourceLocation resourceId, String pack, int packPriority, IResourceManager resourceManager, String method) {
		super(properties, resourceId, pack, packPriority, resourceManager, method);
	}

	@Override
	public void init() {
		super.init();
		parseWeights();
		parseRandomLoops();
		parseSymmetry();
		parseLinked();
	}

	protected void parseWeights() {
		String weightsStr = properties.getProperty("weights");
		if (weightsStr == null) {
			return;
		}

		boolean legacy = resourceId.getPath().startsWith("mcpatcher/ctm/");
		IntList weights = new IntArrayList();
		for (String token : weightsStr.trim().split("[ ,]+")) {
			if (weights.size() == spriteIds.size()) break;
			if (token.isEmpty()) continue;
			String[] bounds = token.split("-", 2);
			try {
				int first = Integer.parseInt(bounds[0]);
				int last = bounds.length == 1 ? first : Integer.parseInt(bounds[1]);
				if (first >= (legacy ? 0 : 1) && last >= first) {
					for (long value = first; value <= last && weights.size() < spriteIds.size(); value++) {
						weights.add((int) value);
					}
					continue;
				}
			} catch (NumberFormatException e) {
				CtmRuleTypes.LOGGER.warn("Invalid weight '{}' in '{}' from '{}'", token, resourceId, packId);
				continue;
			}
			CtmRuleTypes.LOGGER.warn("Invalid weight '{}' in '{}' from '{}'", token, resourceId, packId);
		}
		if (legacy || !weights.isEmpty()) {
			indexProviderFactory = new RandomIndexProvider.WeightedFactory(weights.toIntArray());
		}
	}

	protected void parseRandomLoops() {
		String randomLoopsStr = properties.getProperty("randomLoops");
		if (randomLoopsStr == null) {
			return;
		}

		try {
			int randomLoops = Integer.parseInt(randomLoopsStr.trim());
			if (randomLoops >= 0 && randomLoops <= 9) {
				this.randomLoops = randomLoops;
				return;
			}
			if (randomLoops > 9 && resourceId.getPath().startsWith("mcpatcher/ctm/")) {
				valid = false;
			}
		} catch (NumberFormatException e) {
			// logged below
		}
		CtmRuleTypes.LOGGER.warn("Invalid 'randomLoops' value '" + randomLoopsStr + "' in file '" + resourceId + "' in pack '" + packId + "'");
	}

	protected void parseSymmetry() {
		Symmetry symmetry = PropertiesParsingHelper.parseSymmetry(properties, "symmetry", resourceId, packId);
		if (symmetry != null) {
			this.symmetry = symmetry;
		}
	}

	protected void parseLinked() {
		String linkedStr = properties.getProperty("linked");
		if (linkedStr == null) {
			return;
		}

		linked = Boolean.parseBoolean(linkedStr.trim());
	}

	public RandomIndexProvider.Factory getIndexProviderFactory() {
		return indexProviderFactory;
	}

	public int getRandomLoops() {
		return randomLoops;
	}

	public Symmetry getSymmetry() {
		return symmetry;
	}

	public boolean getLinked() {
		return linked;
	}
}

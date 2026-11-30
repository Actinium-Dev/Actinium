// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.properties;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import javax.annotation.Nullable;
import javax.imageio.ImageIO;

import org.apache.commons.io.FilenameUtils;

import com.google.common.collect.Iterators;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import com.dhj.actinium.resourcepack.ctm.api.client.CtmProperties;
import com.dhj.actinium.resourcepack.ctm.BetterGlass;
import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;
import com.dhj.actinium.resourcepack.ctm.client.resource.ResourceRedirectHandler;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;

public class BaseCtmProperties implements CtmProperties {
	public static final ResourceLocation SPECIAL_SKIP_ID = CtmRuleTypes.asId("special/skip");
	public static final ResourceLocation SPECIAL_DEFAULT_ID = CtmRuleTypes.asId("special/default");

	protected static final int DIRECTION_AMOUNT = EnumFacing.values().length;
	private static final int MCPATCHER_MAX_HEIGHT = 255;
	private static final Pattern MCPATCHER_HEIGHT = Pattern.compile("(\\d+)|(\\d*)-(\\d*)");

	protected Properties properties;
	protected ResourceLocation resourceId;
	protected String packId;
	protected int packPriority;
	protected IResourceManager resourceManager;
	protected String method;

	@Nullable
	protected Set<ResourceLocation> matchTilesSet;
	@Nullable
	protected Predicate<IBlockState> matchBlocksPredicate;
	protected List<ResourceLocation> spriteIds = Collections.emptyList();
	protected Set<ResourceLocation> spriteDependencies = Collections.emptySet();
	@Nullable
	protected EnumSet<EnumFacing> faces;
	@Nullable
	protected Predicate<Biome> biomePredicate;
	@Nullable
	protected IntPredicate heightPredicate;
	@Nullable
	protected Predicate<String> blockEntityNamePredicate;

	protected boolean prioritized = false;
	protected int weight;

	protected boolean valid = true;
	@Nullable
	protected BetterGlass.Pass renderPass;

	public BaseCtmProperties(Properties properties, ResourceLocation resourceId, String pack, int packPriority, IResourceManager resourceManager, String method) {
		this.properties = properties;
		this.resourceId = resourceId;
		this.packId = pack;
		this.packPriority = packPriority;
		this.resourceManager = resourceManager;
		this.method = method;
	}

	@Override
	public Set<ResourceLocation> getSpriteDependencies() {
		return spriteDependencies;
	}

	@Override
	public int compareTo(@Nullable CtmProperties o) {
		if (o instanceof BaseCtmProperties o1) {
			if (prioritized && !o1.prioritized) {
				return 1;
			}
			if (!prioritized && o1.prioritized) {
				return -1;
			}
			int c = Integer.compare(packPriority, o1.packPriority);
			if (c != 0) {
				return c;
			}
			c = Integer.compare(weight, o1.weight);
			if (c != 0) {
				return c;
			}
			return o1.getResourceId().compareTo(getResourceId());
		}
		return 0;
	}

	public void init() {
		parseMatchTiles();
		parseMatchBlocks();
		detectMatches();
		validateMatches();
		parseRenderPass();
		parseTiles();
		parseFaces();
		parseBiomes();
		parseHeights();
		parseLegacyHeights();
		parseName();
		parsePrioritize();
		parseWeight();
		parseResourceCondition();
	}

	@Nullable
	public BetterGlass.Pass getRenderPass() {
		return renderPass;
	}

	protected void parseRenderPass() {
		String value = properties.getProperty("renderPass");
		if (value == null || value.isBlank() || value.trim().equals("-1")) return;
		try {
			renderPass = BetterGlass.Pass.parse(value);
			if (matchBlocksPredicate == null || matchTilesSet != null) {
				throw new IllegalArgumentException("renderPass requires block matching without matchTiles");
			}
		} catch (IllegalArgumentException exception) {
			CtmRuleTypes.LOGGER.warn("Invalid renderPass '{}' in {} ({})", value, resourceId, packId, exception);
			valid = false;
		}
	}

	protected void parseMatchTiles() {
		matchTilesSet = PropertiesParsingHelper.parseMatchTiles(properties, "matchTiles", resourceId, packId);
		if (matchTilesSet != null && matchTilesSet.isEmpty()) {
			valid = false;
		}
	}

	protected void parseMatchBlocks() {
		matchBlocksPredicate = PropertiesParsingHelper.parseBlockStates(properties, "matchBlocks", resourceId, packId);
		String metadata = properties.getProperty("metadata");
		if (metadata != null) {
			int mask = PropertiesParsingHelper.metadataMask(metadata.trim().replaceAll("\\s+", ","));
			if (mask == 0) {
				CtmRuleTypes.LOGGER.warn("Invalid metadata selector '{}' in {} ({})", metadata, resourceId, packId);
				valid = false;
			} else {
				Predicate<IBlockState> blocks = matchBlocksPredicate;
				matchBlocksPredicate = state -> (blocks == null || blocks.test(state))
						&& (mask & 1 << state.getBlock().getMetaFromState(state)) != 0;
			}
		}
		if (matchBlocksPredicate == PropertiesParsingHelper.EMPTY_BLOCK_STATE_PREDICATE) {
			valid = false;
		}
	}

	protected void detectMatches() {
		String baseName = FilenameUtils.getBaseName(resourceId.getPath());
		if (matchBlocksPredicate == null && baseName.startsWith("block_")) {
			ResourceLocation id = new ResourceLocation(baseName.substring(6));
			if (Block.REGISTRY.containsKey(id)) {
				Block block = Block.REGISTRY.getObject(id);
				matchBlocksPredicate = state -> state.getBlock() == block;
			}
		}
	}

	protected void validateMatches() {
		if (matchTilesSet == null && matchBlocksPredicate == null) {
			CtmRuleTypes.LOGGER.error("No tile or block matches provided in file '" + resourceId + "' in pack '" + packId + "'");
			valid = false;
		}
	}

	protected void parseTiles() {
		String tilesStr = properties.getProperty("tiles");
		if (resourceId.getPath().startsWith("mcpatcher/") && (tilesStr == null || tilesStr.isBlank())) {
			tilesStr = discoverTiles();
		}
		if (tilesStr == null) {
			CtmRuleTypes.LOGGER.error("No 'tiles' value provided in file '{}' in pack '{}'", resourceId, packId);
			valid = false;
			return;
		}

		String[] tileStrs = tilesStr.trim().split("[ ,]");
		if (tileStrs.length != 0) {
			spriteIds = new ObjectArrayList<>();
			spriteDependencies = new ObjectOpenHashSet<>();

			String basePath = FilenameUtils.getPath(resourceId.getPath());
			String spriteBasePath;
			if (basePath.startsWith("textures/")) {
				spriteBasePath = basePath.substring(9);
			} else if (basePath.startsWith("optifine/")) {
				spriteBasePath = ResourceRedirectHandler.SPRITE_PATH_START + basePath.substring(9);
			} else if (basePath.startsWith("mcpatcher/")) {
				spriteBasePath = ResourceRedirectHandler.SPRITE_PATH_START + basePath;
			} else {
				spriteBasePath = null;
			}

			for (int i = 0; i < tileStrs.length; i++) {
				String tileStr = tileStrs[i];
				if (tileStr.isEmpty()) {
					continue;
				}

				if (tileStr.endsWith("<skip>") || tileStr.endsWith("<skip>.png")) {
					spriteIds.add(SPECIAL_SKIP_ID);
					continue;
				} else if (tileStr.endsWith("<default>") || tileStr.endsWith("<default>.png")) {
					spriteIds.add(SPECIAL_DEFAULT_ID);
					continue;
				}

				String[] rangeParts = tileStr.split("-", 2);
				if (rangeParts.length == 2) {
					try {
						int min = Integer.parseInt(rangeParts[0]);
						int max = Integer.parseInt(rangeParts[1]);
						if (min <= max) {
							if (spriteBasePath != null) {
								for (int tile = min; tile <= max; tile++) {
									ResourceLocation spriteId = new ResourceLocation(resourceId.getNamespace(), spriteBasePath + tile);
									spriteIds.add(spriteId);
									spriteDependencies.add(spriteId);
								}
							} else {
								for (int tile = min; tile <= max; tile++) {
									spriteIds.add(TextureMap.LOCATION_MISSING_TEXTURE);
								}
							}
						} else {
							CtmRuleTypes.LOGGER.warn("Invalid 'tiles' element '" + tileStr + "' at index " + i + " in file '" + resourceId + "' in pack '" + packId + "'");
						}
						continue;
					} catch (NumberFormatException e) {
						// fall through to path parsing
					}
				}

				String[] parts = tileStr.split(":", 2);
				String namespace = null;
				String path;
				if (parts.length > 1) {
					namespace = parts[0];
					path = parts[1];
				} else {
					path = parts[0];
				}

				if (path.endsWith(".png")) {
					path = path.substring(0, path.length() - 4);
				}

				if (namespace == null) {
					if (path.startsWith("assets/minecraft/")) {
						path = path.substring(17);
					} else if (path.startsWith("./")) {
						path = basePath + path.substring(2);
					} else if (path.startsWith("~/")) {
						path = "optifine/" + path.substring(2);
					} else if (path.startsWith("/")) {
						path = "optifine/" + path.substring(1);
					}

					if (!path.startsWith("textures/") && !path.startsWith("optifine/") && !path.startsWith("mcpatcher/")) {
						path = basePath + path;
					}

					if (path.startsWith("optifine/") || path.startsWith("mcpatcher/")) {
						namespace = resourceId.getNamespace();
					}
				} else {
					if (!path.contains("/")) {
						// 1.12.2 vanilla block textures live under textures/blocks/ (plural)
						path = "textures/blocks/" + path;
					} else if (!path.startsWith("textures/") && !path.startsWith("optifine/") && !path.startsWith("mcpatcher/")) {
						path = "textures/" + path;
					}
				}

				if (path.startsWith("textures/")) {
					path = path.substring(9);
				} else if (path.startsWith("optifine/")) {
					path = ResourceRedirectHandler.SPRITE_PATH_START + path.substring(9);
				} else if (path.startsWith("mcpatcher/")) {
					path = ResourceRedirectHandler.SPRITE_PATH_START + path;
				} else {
					spriteIds.add(TextureMap.LOCATION_MISSING_TEXTURE);
					continue;
				}

				if (namespace == null) {
					namespace = "minecraft";
				}

				ResourceLocation spriteId = new ResourceLocation(namespace, path);
				spriteIds.add(spriteId);
				spriteDependencies.add(spriteId);
			}
		}
		if (spriteIds.isEmpty()) {
			CtmRuleTypes.LOGGER.error("CTM file '{}' in pack '{}' has no resolvable tiles", resourceId, packId);
			valid = false;
		}
	}

	private String discoverTiles() {
		String basePath = FilenameUtils.getPath(resourceId.getPath());
		int count = 0;
		while (true) {
			ResourceLocation tile = new ResourceLocation(resourceId.getNamespace(), basePath + count + ".png");
			try (IResource resource = resourceManager.getResource(tile)) {
				if (ImageIO.read(resource.getInputStream()) == null) {
					throw new IOException("Unsupported image data");
				}
			} catch (FileNotFoundException e) {
				break;
			} catch (IOException e) {
				CtmRuleTypes.LOGGER.warn("Failed to read tile '{}' for file '{}' in pack '{}'", tile, resourceId, packId, e);
				break;
			}
			count++;
		}
		return count == 0 ? "" : "0-" + (count - 1);
	}

	protected void parseFaces() {
		String facesStr = properties.getProperty("faces");
		if (facesStr == null) {
			return;
		}

		String[] faceStrs = facesStr.trim().split("[ ,]");
		if (faceStrs.length != 0) {
			faces = EnumSet.noneOf(EnumFacing.class);

			for (int i = 0; i < faceStrs.length; i++) {
				String faceStr = faceStrs[i];
				if (faceStr.isEmpty()) {
					continue;
				}

				String faceStr1 = faceStr.toUpperCase(Locale.ROOT);
				if (faceStr1.equals("BOTTOM")) {
					faces.add(EnumFacing.DOWN);
				} else if (faceStr1.equals("TOP")) {
					faces.add(EnumFacing.UP);
				} else if (faceStr1.equals("SIDES")) {
					Iterators.addAll(faces, EnumFacing.Plane.HORIZONTAL.iterator());
				} else if (faceStr1.equals("ALL")) {
					faces = null;
					return;
				} else {
					try {
						faces.add(EnumFacing.valueOf(faceStr1));
					} catch (IllegalArgumentException e) {
						CtmRuleTypes.LOGGER.warn("Unknown 'faces' element '" + faceStr + "' at index " + i + " in file '" + resourceId + "' in pack '" + packId + "'");
					}
				}
			}

			if (faces.isEmpty()) {
				valid = false;
			} else if (faces.size() == DIRECTION_AMOUNT) {
				faces = null;
			}
		} else {
			valid = false;
		}
	}

	protected void parseBiomes() {
		String biomesStr = properties.getProperty("biomes");
		if (biomesStr == null) {
			return;
		}

		biomesStr = biomesStr.trim();
		if (!biomesStr.isEmpty()) {
			boolean negate = false;
			if (biomesStr.charAt(0) == '!') {
				negate = true;
				biomesStr = biomesStr.substring(1);
			}

			String[] biomeStrs = biomesStr.split(" ");
			if (biomeStrs.length != 0) {
				ObjectOpenHashSet<Biome> biomes = new ObjectOpenHashSet<>();

				for (int i = 0; i < biomeStrs.length; i++) {
					String biomeStr = biomeStrs[i];
					if (biomeStr.isEmpty()) {
						continue;
					}

					ResourceLocation biomeId = new ResourceLocation(biomeStr.toLowerCase(Locale.ROOT));
					Biome biome = Biome.REGISTRY.getObject(biomeId);
					if (biome == null && biomeId.getNamespace().equals("minecraft")) {
						String legacyName = biomeId.getPath().replace("_", "");
						for (Biome candidate : Biome.REGISTRY) {
							if (candidate.getBiomeName().toLowerCase(Locale.ROOT).replace(" ", "").equals(legacyName)) {
								biome = candidate;
								break;
							}
						}
					}
					if (biome != null) {
						biomes.add(biome);
					} else {
						CtmRuleTypes.LOGGER.warn("Unknown biome {} in {} ({})", biomeId, resourceId, packId);
					}
				}

				biomePredicate = Set.copyOf(biomes)::contains;
				if (negate) {
					biomePredicate = biomePredicate.negate();
				}
			} else if (!negate) {
				valid = false;
			}
		} else {
			valid = false;
		}
	}

	protected void parseHeights() {
		String heightsStr = properties.getProperty("heights");
		boolean legacy = resourceId.getPath().startsWith("mcpatcher/ctm/");
		if (heightsStr == null || legacy && heightsStr.isBlank()) {
			return;
		}

		String[] heightStrs = heightsStr.trim().split("[,\\s]+");
		if (heightStrs.length != 0) {
			ObjectArrayList<IntPredicate> predicateList = new ObjectArrayList<>();

			for (int i = 0; i < heightStrs.length; i++) {
				String heightStr = heightStrs[i];
				if (heightStr.isEmpty()) {
					continue;
				}
				if (legacy) {
					var range = MCPATCHER_HEIGHT.matcher(heightStr);
					if (range.matches()) {
						try {
							String value = range.group(1);
							int min = value != null ? Integer.parseInt(value)
									: range.group(2).isEmpty() ? 0 : Integer.parseInt(range.group(2));
							int max = value != null ? min : range.group(3).isEmpty() ? MCPATCHER_MAX_HEIGHT : Integer.parseInt(range.group(3));
							int end = Math.min(max, MCPATCHER_MAX_HEIGHT);
							predicateList.add(y -> y >= min && y <= end);
						} catch (NumberFormatException e) {
							CtmRuleTypes.LOGGER.warn("Invalid height {} in {} ({})", heightStr, resourceId, packId);
						}
						continue;
					}
				}

				String[] parts = heightStr.split("\\.\\.", 2);
				if (parts.length == 2) {
					try {
						if (parts[1].isEmpty()) {
							int min = Integer.parseInt(parts[0]);
							predicateList.add(y -> y >= min);
						} else if (parts[0].isEmpty()) {
							int max = Integer.parseInt(parts[1]);
							predicateList.add(y -> y <= max);
						} else {
							int min = Integer.parseInt(parts[0]);
							int max = Integer.parseInt(parts[1]);
							if (min < max) {
								predicateList.add(y -> y >= min && y <= max);
							} else if (min > max) {
								predicateList.add(y -> y >= max && y <= min);
							} else {
								predicateList.add(y -> y == min);
							}
						}
						continue;
					} catch (NumberFormatException e) {
						// fall through
					}
				} else if (parts.length == 1) {
					String heightStr1 = heightStr.replaceAll("[()]", "");
					if (!heightStr1.isEmpty()) {
						int separatorIndex = heightStr1.indexOf('-', heightStr1.charAt(0) == '-' ? 1 : 0);
						try {
							if (separatorIndex == -1) {
								int height = Integer.parseInt(heightStr1);
								predicateList.add(y -> y == height);
							} else {
								int min = Integer.parseInt(heightStr1.substring(0, separatorIndex));
								int max = Integer.parseInt(heightStr1.substring(separatorIndex + 1));
								if (min < max) {
									predicateList.add(y -> y >= min && y <= max);
								} else if (min > max) {
									predicateList.add(y -> y >= max && y <= min);
								} else {
									predicateList.add(y -> y == min);
								}
							}
							continue;
						} catch (NumberFormatException e) {
							// fall through
						}
					}
				}
				CtmRuleTypes.LOGGER.warn("Invalid 'heights' element '" + heightStr + "' at index " + i + " in file '" + resourceId + "' in pack '" + packId + "'");
			}

			if (!predicateList.isEmpty()) {
				IntPredicate[] predicateArray = predicateList.toArray(new IntPredicate[0]);
				heightPredicate = y -> {
					for (IntPredicate predicate : predicateArray) {
						if (predicate.test(y)) {
							return true;
						}
					}
					return false;
				};
			} else {
				valid = false;
			}
		} else {
			valid = false;
		}
	}

	protected void parseLegacyHeights() {
		if (heightPredicate == null) {
			String minHeightStr = properties.getProperty("minHeight");
			String maxHeightStr = properties.getProperty("maxHeight");
			boolean hasMinHeight = minHeightStr != null;
			boolean hasMaxHeight = maxHeightStr != null;
			if (hasMinHeight || hasMaxHeight) {
				int min = 0;
				int max = 0;
				if (hasMinHeight) {
					try {
						min = Integer.parseInt(minHeightStr.trim());
					} catch (NumberFormatException e) {
						CtmRuleTypes.LOGGER.warn("Invalid 'minHeight' value '" + minHeightStr + "' in file '" + resourceId + "' in pack '" + packId + "'");
						hasMinHeight = false;
					}
				}
				if (hasMaxHeight) {
					try {
						max = Integer.parseInt(maxHeightStr.trim());
					} catch (NumberFormatException e) {
						CtmRuleTypes.LOGGER.warn("Invalid 'maxHeight' value '" + maxHeightStr + "' in file '" + resourceId + "' in pack '" + packId + "'");
						hasMaxHeight = false;
					}
				}

				if (resourceId.getPath().startsWith("mcpatcher/ctm/")) {
					int first = hasMinHeight ? Math.max(0, min) : 0;
					int last = hasMaxHeight ? Math.min(max, MCPATCHER_MAX_HEIGHT) : MCPATCHER_MAX_HEIGHT;
					if (first != 0 || last != MCPATCHER_MAX_HEIGHT) heightPredicate = y -> y >= first && y <= last;
					return;
				}
				int finalMin = min;
				int finalMax = max;
				if (hasMinHeight && hasMaxHeight) {
					if (finalMin < finalMax) {
						heightPredicate = y -> y >= finalMin && y <= finalMax;
					} else if (finalMin > finalMax) {
						heightPredicate = y -> y >= finalMax && y <= finalMin;
					} else {
						heightPredicate = y -> y == finalMin;
					}
				} else if (hasMinHeight) {
					heightPredicate = y -> y >= finalMin;
				} else if (hasMaxHeight) {
					heightPredicate = y -> y <= finalMax;
				}
			}
		}
	}

	protected void parseName() {
		String nameStr = properties.getProperty("name");
		if (nameStr == null) {
			return;
		}

		nameStr = nameStr.trim();

		boolean isPattern;
		boolean caseInsensitive;
		if (nameStr.startsWith("regex:")) {
			nameStr = nameStr.substring(6);
			isPattern = false;
			caseInsensitive = false;
		} else if (nameStr.startsWith("iregex:")) {
			nameStr = nameStr.substring(7);
			isPattern = false;
			caseInsensitive = true;
		} else if (nameStr.startsWith("pattern:")) {
			nameStr = nameStr.substring(8);
			isPattern = true;
			caseInsensitive = false;
		} else if (nameStr.startsWith("ipattern:")) {
			nameStr = nameStr.substring(9);
			isPattern = true;
			caseInsensitive = true;
		} else {
			blockEntityNamePredicate = nameStr::equals;
			return;
		}

		String patternStr = nameStr;
		if (isPattern) {
			patternStr = Pattern.quote(patternStr);
			patternStr = patternStr.replace("?", "\\E.\\Q");
			patternStr = patternStr.replace("*", "\\E.*\\Q");
		}
		Pattern pattern = Pattern.compile(patternStr, caseInsensitive ? Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE : 0);
		blockEntityNamePredicate = blockEntityName -> pattern.matcher(blockEntityName).matches();
	}

	protected void parsePrioritize() {
		String prioritizeStr = properties.getProperty("prioritize");
		if (prioritizeStr == null) {
			prioritized = matchTilesSet != null;
			return;
		}

		prioritized = Boolean.parseBoolean(prioritizeStr.trim());
	}

	protected void parseWeight() {
		String value = properties.getProperty("weight");
		if (value == null) {
			return;
		}
		try {
			weight = Integer.parseInt(value.trim());
		} catch (NumberFormatException e) {
			CtmRuleTypes.LOGGER.warn("Invalid 'weight' value '{}' in file '{}' in pack '{}'", value, resourceId, packId);
		}
	}

	protected void parseResourceCondition() {
		String conditionsStr = properties.getProperty("resourceCondition");
		if (conditionsStr == null) {
			return;
		}

		String[] conditionStrs = conditionsStr.trim().split("\\|");
		String defaultPackName = "Default";

		for (int i = 0; i < conditionStrs.length; i++) {
			String conditionStr = conditionStrs[i];
			if (conditionStr.isEmpty()) {
				continue;
			}

			String[] parts = conditionStr.split("@", 2);
			if (parts.length != 0) {
				ResourceLocation resourceId = new ResourceLocation(parts[0]);
				String packStr = parts.length > 1 ? parts[1] : null;

				List<IResource> resources;
				try {
					resources = resourceManager.getAllResources(resourceId);
				} catch (Exception e) {
					resources = Collections.emptyList();
				}

				if (packStr == null || packStr.equals("default")) {
					if (!resources.isEmpty()) {
						IResource topResource = resources.get(resources.size() - 1);
						if (!topResource.getResourcePackName().equals(defaultPackName)) {
							CtmRuleTypes.LOGGER.debug("Invalidating '{}' because resource '{}' comes from pack '{}' instead of default pack '{}'", this.resourceId, resourceId, topResource.getResourcePackName(), defaultPackName);
							valid = false;
							break;
						}
					}
				} else if (packStr.equals("programmer_art")) {
					if (!resources.isEmpty()) {
						IResource topResource = resources.get(resources.size() - 1);
						if (!topResource.getResourcePackName().contains("programmer_art")) {
							CtmRuleTypes.LOGGER.debug("Invalidating '{}' because resource '{}' comes from pack '{}' without programmer_art", this.resourceId, resourceId, topResource.getResourcePackName());
							valid = false;
							break;
						}
					}
				} else {
					CtmRuleTypes.LOGGER.warn("Unknown pack '" + packStr + "' in 'resourceCondition' element '" + conditionStr + "' at index " + i + " in file '" + this.resourceId + "' in pack '" + packId + "'");
				}
			} else {
				CtmRuleTypes.LOGGER.warn("Invalid 'resourceCondition' element '" + conditionStr + "' at index " + i + " in file '" + resourceId + "' in pack '" + packId + "'");
			}
		}
	}

	protected boolean isValid() {
		return valid;
	}

	public Properties getProperties() {
		return properties;
	}

	public ResourceLocation getResourceId() {
		return resourceId;
	}

	public String getPackId() {
		return packId;
	}

	public int getPackPriority() {
		return packPriority;
	}

	public String getMethod() {
		return method;
	}

	@Nullable
	public Set<ResourceLocation> getMatchTilesSet() {
		return matchTilesSet;
	}

	@Nullable
	public Predicate<IBlockState> getMatchBlocksPredicate() {
		return matchBlocksPredicate;
	}

	public List<ResourceLocation> getSpriteIds() {
		return spriteIds;
	}

	@Nullable
	public EnumSet<EnumFacing> getFaces() {
		return faces;
	}

	@Nullable
	public Predicate<Biome> getBiomePredicate() {
		return biomePredicate;
	}

	@Nullable
	public IntPredicate getHeightPredicate() {
		return heightPredicate;
	}

	@Nullable
	public Predicate<String> getBlockEntityNamePredicate() {
		return blockEntityNamePredicate;
	}

	public boolean isPrioritized() {
		return prioritized;
	}

	public static <T extends BaseCtmProperties> Factory<T> wrapFactory(Factory<T> factory) {
		return (properties, resourceId, pack, packPriority, resourceManager, method) -> {
			T ctmProperties = factory.createProperties(properties, resourceId, pack, packPriority, resourceManager, method);
			if (ctmProperties == null) {
				return null;
			}
			ctmProperties.init();
			if (ctmProperties.isValid()) {
				return ctmProperties;
			}
			CtmRuleTypes.LOGGER.debug("Invalid CTM properties in file '{}' in pack '{}'", resourceId, pack);
			return null;
		};
	}
}

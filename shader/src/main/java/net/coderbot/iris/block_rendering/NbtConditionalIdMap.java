package net.coderbot.iris.block_rendering;

import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.shaderpack.materialmap.PropertiesTokenizer;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.ResourceLocation;

import java.util.Map;
import java.util.Set;

/**
 * Maps objects with specific NBT properties to shader IDs.
 */
public class NbtConditionalIdMap<K> {
	private record PropertyMatcher(String key, String[] path, String expectedValue, long expectedLong,
	                               boolean hasExpectedLong, double expectedDouble, boolean hasExpectedDouble) {
		boolean hasPath() {
			return path != null;
		}

		boolean isExistenceOnly() {
			return expectedValue == null;
		}
	}

    private final Map<K, ObjectArrayList<NbtCondition>> conditionsByKey = new Object2ObjectOpenHashMap<>();

    private static boolean matchesNbtValue(NBTBase tag, PropertyMatcher matcher) {
        return switch (tag.getId()) {
            case 1 -> matcher.hasExpectedLong() && ((NBTTagByte) tag).getLong() == matcher.expectedLong();
            case 2 -> matcher.hasExpectedLong() && ((NBTTagShort) tag).getLong() == matcher.expectedLong();
            case 3 -> matcher.hasExpectedLong() && ((NBTTagInt) tag).getLong() == matcher.expectedLong();
            case 4 -> matcher.hasExpectedLong() && ((NBTTagLong) tag).getLong() == matcher.expectedLong();
            case 5 -> matcher.hasExpectedDouble() && ((NBTTagFloat) tag).getDouble() == matcher.expectedDouble();
            case 6 -> matcher.hasExpectedDouble() && ((NBTTagDouble) tag).getDouble() == matcher.expectedDouble();
            case 8 -> matchesStringValue((NBTTagString) tag, matcher);
            default -> matcher.expectedValue() != null
                && matcher.expectedValue().equals(PropertiesTokenizer.stripQuotes(tag.toString()));
        };
    }

    private static boolean matchesPath(NBTBase tag, String[] path, int depth, PropertyMatcher matcher) {
        if (depth == path.length) {
            return matcher.isExistenceOnly() || matchesNbtValue(tag, matcher);
        }

        String segment = path[depth];
        if (tag instanceof NBTTagCompound compound) {
            if (!compound.hasKey(segment)) {
                return false;
            }

            return matchesPath(compound.getTag(segment), path, depth + 1, matcher);
        }

        if (tag instanceof NBTTagList list) {
            for (int i = 0; i < list.tagCount(); i++) {
                NBTBase child = list.get(i);
                if (matchesPath(child, path, depth, matcher)) {
                    return true;
                }
            }
        }

        return false;
    }

	public void addCondition(K key, Map<String, PropertiesTokenizer.NbtValue> nbtProperties, int shaderId) {
        addCondition(key, nbtProperties, shaderId, IntSets.emptySet());
	}

    /**
     * Captures a private metadata snapshot while retaining the public JDK collection entry point.
     */
    public void addCondition(K key, Map<String, PropertiesTokenizer.NbtValue> nbtProperties, int shaderId, Set<Integer> metas) {
        if (metas instanceof IntSet primitiveMetas) {
            addCondition(key, nbtProperties, shaderId, primitiveMetas);
            return;
        }
        addConditionSnapshot(key, nbtProperties, shaderId, ReadOnlyIntSets.view(new IntLinkedOpenHashSet(metas)));
    }

    /**
     * Copies primitive metadata without boxing its elements.
     */
    public void addCondition(K key, Map<String, PropertiesTokenizer.NbtValue> nbtProperties, int shaderId, IntSet metas) {
        addConditionSnapshot(key, nbtProperties, shaderId, ReadOnlyIntSets.view(new IntLinkedOpenHashSet(metas)));
    }

    public boolean hasConditions(K key) {
        return conditionsByKey.containsKey(key);
    }

    public boolean isEmpty() {
        return conditionsByKey.isEmpty();
    }

    public int resolve(K key, NBTTagCompound nbt) {
        return resolve(key, nbt, null);
    }

    private void addConditionSnapshot(K key, Map<String, PropertiesTokenizer.NbtValue> nbtProperties, int shaderId, IntSet metas) {
		PropertyMatcher[] matchers = new PropertyMatcher[nbtProperties.size()];
		int i = 0;

		for (Map.Entry<String, PropertiesTokenizer.NbtValue> entry : nbtProperties.entrySet()) {
			String nbtKey = entry.getKey();
			PropertiesTokenizer.NbtValue nbtValue = entry.getValue();

			String expectedValue = null;
			long expectedLong = 0L;
			boolean hasExpectedLong = false;
			double expectedDouble = 0.0D;
			boolean hasExpectedDouble = false;

			if (nbtValue != null) {
				expectedValue = nbtValue.value();

				if (!nbtValue.literal()) {
					Long registryId = resolveRegistryId(expectedValue);
					if (registryId != null) {
						expectedLong = registryId;
						hasExpectedLong = true;
					}

					try {
						expectedLong = Long.parseLong(expectedValue);
						hasExpectedLong = true;
					} catch (NumberFormatException ignored) {
						if ("true".equalsIgnoreCase(expectedValue)) {
							expectedLong = 1L;
							hasExpectedLong = true;
						} else if ("false".equalsIgnoreCase(expectedValue)) {
							expectedLong = 0L;
							hasExpectedLong = true;
						}
					}

					try {
						expectedDouble = Double.parseDouble(expectedValue);
						hasExpectedDouble = true;
					} catch (NumberFormatException ignored) {
					}
				}
			}

			String[] path = nbtKey.contains(".") ? nbtKey.split("\\.") : null;
			matchers[i++] = new PropertyMatcher(nbtKey, path, expectedValue, expectedLong, hasExpectedLong,
				expectedDouble, hasExpectedDouble);
        }

        conditionsByKey.computeIfAbsent(key, ignored -> new ObjectArrayList<>())
                       .add(new NbtCondition(matchers, metas, shaderId));
	}

	private static boolean matchesNbt(NBTTagCompound nbt, PropertyMatcher[] matchers) {
		for (PropertyMatcher matcher : matchers) {
			if (matcher.hasPath()) {
				if (!matchesPath(nbt, matcher.path(), 0, matcher)) {
					return false;
				}
				continue;
			}

			if (!nbt.hasKey(matcher.key())) {
				return false;
			}

			if (!matcher.isExistenceOnly() && !matchesNbtValue(nbt.getTag(matcher.key()), matcher)) {
				return false;
			}
		}

		return true;
	}

    public int resolve(K key, NBTTagCompound nbt, Integer metadata) {
        ObjectArrayList<NbtCondition> conditions = conditionsByKey.get(key);
        if (conditions == null) {
            return -1;
        }

        final var conditionsSize = conditions.size();
        final Object[] conditionsArray = conditions.elements();
        for (int conditionIndex = 0; conditionIndex < conditionsSize; conditionIndex++) {
            NbtCondition condition = (NbtCondition) conditionsArray[conditionIndex];
            if (metadata != null && !condition.metas().isEmpty() && !condition.metas().contains(metadata.intValue())) {
                continue;
            }
            if (matchesNbt(nbt, condition.matchers())) {
                return condition.shaderId();
			}
		}

        return -1;
	}

    private record NbtCondition(PropertyMatcher[] matchers, IntSet metas, int shaderId) {
	}

	private static boolean matchesStringValue(NBTTagString tag, PropertyMatcher matcher) {
		String actual = tag.getString();
		if (matcher.expectedValue() != null && matcher.expectedValue().equals(actual)) {
			return true;
		}

		if (matcher.hasExpectedLong()) {
			try {
				return Long.parseLong(actual) == matcher.expectedLong();
			} catch (NumberFormatException ignored) {
			}
		}

		if (matcher.hasExpectedDouble()) {
			try {
				return Double.parseDouble(actual) == matcher.expectedDouble();
			} catch (NumberFormatException ignored) {
			}
		}

		return false;
	}

	private static Long resolveRegistryId(String value) {
		if (!value.contains(":")) {
			return null;
		}

		ResourceLocation location;
		try {
			location = new ResourceLocation(value);
		} catch (IllegalArgumentException e) {
			Iris.logger.warn("Could not parse '{}' as an NBT registry name", value);
			return null;
		}

		Item item = Item.REGISTRY.getObject(location);
		if (item != null) {
			return (long) Item.getIdFromItem(item);
		}

		Block block = Block.REGISTRY.getObject(location);
		if (block != null) {
			return (long) Block.getIdFromBlock(block);
		}

		return null;
	}
}

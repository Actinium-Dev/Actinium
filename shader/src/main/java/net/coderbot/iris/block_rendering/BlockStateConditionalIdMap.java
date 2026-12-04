package net.coderbot.iris.block_rendering;

import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;

import java.util.Map;
import java.util.Set;

/**
 * Resolves shader block IDs from runtime-visible blockstate properties.
 */
public class BlockStateConditionalIdMap {
    private final Reference2ObjectMap<Block, ObjectArrayList<StateCondition>> conditionsByBlock = new Reference2ObjectOpenHashMap<>();

    /**
     * Captures metadata supplied through the public JDK collection entry point.
     */
    public void addCondition(Block block, Set<Integer> metas, Map<String, String> stateProperties, int shaderId) {
        if (metas instanceof IntSet primitiveMetas) {
            addCondition(block, primitiveMetas, stateProperties, shaderId);
            return;
        }
        if (stateProperties.isEmpty()) return;
        IntSet conditionMetas = metas.isEmpty() ? IntSets.emptySet() : ReadOnlyIntSets.view(new IntLinkedOpenHashSet(metas));
        addConditionSnapshot(block, conditionMetas, stateProperties, shaderId);
    }

    /**
     * Copies primitive metadata without boxing its elements.
     */
    public void addCondition(Block block, IntSet metas, Map<String, String> stateProperties, int shaderId) {
		if (stateProperties.isEmpty()) {
            return;
        }

        IntSet conditionMetas = metas.isEmpty() ? IntSets.emptySet() : ReadOnlyIntSets.view(new IntLinkedOpenHashSet(metas));
        addConditionSnapshot(block, conditionMetas, stateProperties, shaderId);
    }

    private void addConditionSnapshot(Block block, IntSet conditionMetas, Map<String, String> stateProperties, int shaderId) {
		Map<String, String> conditionStateProperties = Map.copyOf(stateProperties);
        conditionsByBlock.computeIfAbsent(block, ignored -> new ObjectArrayList<>())
			.add(new StateCondition(conditionMetas, conditionStateProperties, shaderId));
    }

	public int resolve(Block block, int metadata, IBlockState state) {
        ObjectArrayList<StateCondition> conditions = conditionsByBlock.get(block);
		if (conditions == null) {
			return -1;
		}

        final var conditionsSize = conditions.size();
        final Object[] conditionsArray = conditions.elements();
        for (int conditionIndex = 0; conditionIndex < conditionsSize; conditionIndex++) {
            StateCondition condition = (StateCondition) conditionsArray[conditionIndex];
			if (!condition.metas().isEmpty() && !condition.metas().contains(metadata)) {
				continue;
			}

			if (matchesStateProperties(state, condition.stateProperties())) {
				return condition.shaderId();
			}
		}

		return -1;
	}

    public boolean isEmpty() {
        return conditionsByBlock.isEmpty();
    }

    private record StateCondition(IntSet metas, Map<String, String> stateProperties, int shaderId) {
    }

	private static boolean matchesStateProperties(IBlockState state, Map<String, String> stateProperties) {
		Map<IProperty<?>, Comparable<?>> properties = state.getProperties();

		for (Map.Entry<String, String> required : stateProperties.entrySet()) {
			IProperty<?> property = findProperty(properties, required.getKey());
			if (property == null) {
				return false;
			}

			Comparable<?> value = properties.get(property);
			if (value == null || !required.getValue().equalsIgnoreCase(getPropertyValueName(property, value))) {
				return false;
			}
		}

		return true;
	}

	private static IProperty<?> findProperty(Map<IProperty<?>, Comparable<?>> properties, String propertyName) {
		for (IProperty<?> property : properties.keySet()) {
			if (property.getName().equalsIgnoreCase(propertyName)) {
				return property;
			}
		}

		return null;
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	private static String getPropertyValueName(IProperty property, Comparable value) {
		return property.getName(value);
	}
}

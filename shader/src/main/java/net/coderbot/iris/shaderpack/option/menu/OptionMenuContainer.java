package net.coderbot.iris.shaderpack.option.menu;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;
import net.coderbot.iris.Iris;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.option.ProfileSet;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class OptionMenuContainer {
	public final OptionMenuElementScreen mainScreen;
    public final Map<String, OptionMenuElementScreen> subScreens = new Object2ObjectOpenHashMap<>();

    private final List<OptionMenuOptionElement> usedOptionElements = new ObjectArrayList<>();
    private final List<String> usedOptions = new ObjectArrayList<>();
    private final List<String> unusedOptions = new ObjectArrayList<>(); // To be used when screens contain a "*" element
    private final Object2IntMap<List<OptionMenuElement>> unusedOptionDumpQueue = new Object2IntOpenHashMap<>(); // Used by screens with "*" element
	@Getter private final ProfileSet profiles;
    @Getter private final ProfileSet profiles2;

	public OptionMenuContainer(ShaderProperties shaderProperties, ShaderPackOptions shaderPackOptions, ProfileSet profiles) {
		this.profiles = profiles;
        this.profiles2 = ProfileSet.fromTree(shaderProperties.getProfiles2(), shaderPackOptions.getOptionSet());

		// note: if the Shader Pack does not provide a list of options for the main screen, then dump all options on to
		// the main screen by default.
		this.mainScreen = new OptionMenuMainElementScreen(
			this, shaderProperties, shaderPackOptions,
			shaderProperties.getMainScreenOptions().orElseGet(() -> Collections.singletonList("*")),
			shaderProperties.getMainScreenColumnCount());

		this.unusedOptions.addAll(shaderPackOptions.getOptionSet().getBooleanOptions().keySet());
		this.unusedOptions.addAll(shaderPackOptions.getOptionSet().getStringOptions().keySet());

        Object2IntMap<String> subScreenColumnCounts = shaderProperties.getSubScreenColumnCount();
		shaderProperties.getSubScreenOptions().forEach((screenKey, options) -> {
            Optional<Integer> columnCount = subScreenColumnCounts.containsKey(screenKey)
                ? Optional.of(subScreenColumnCounts.getInt(screenKey))
                : Optional.empty();
			subScreens.put(screenKey, new OptionMenuSubElementScreen(
                screenKey, this, shaderProperties, shaderPackOptions, options, columnCount));
		});

		// Dump all unused options into screens containing "*"
        for (var iterator = FastutilIterators.fastIterator(unusedOptionDumpQueue); iterator.hasNext(); ) {
            var entry = iterator.next();
            List<OptionMenuElement> elementsToInsert = new ObjectArrayList<>();
            ObjectArrayList<String> unusedOptionsCopy = new ObjectArrayList<>(this.unusedOptions);
            final var unusedOptionsCopySize = unusedOptionsCopy.size();
            final Object[] unusedOptionsCopyArray = unusedOptionsCopy.elements();
            for (int optionIdIndex = 0; optionIdIndex < unusedOptionsCopySize; optionIdIndex++) {
                String optionId = (String) unusedOptionsCopyArray[optionIdIndex];
				try {
					OptionMenuElement element = OptionMenuElement.create(optionId, this, shaderProperties, shaderPackOptions);
					if (element != null) {
						elementsToInsert.add(element);

						if (element instanceof OptionMenuOptionElement) {
							this.notifyOptionAdded(optionId, (OptionMenuOptionElement) element);
						}
					}
				} catch (IllegalArgumentException error) {
					Iris.logger.warn(error);

					elementsToInsert.add(OptionMenuElement.EMPTY);
				}
			}

            entry.getKey().addAll(entry.getIntValue(), elementsToInsert);
		}
	}

	// Screens will call this when they contain a "*" element, so that the list of
	// unused options can be added after all other screens have been resolved
	public void queueForUnusedOptionDump(int index, List<OptionMenuElement> elementList) {
		this.unusedOptionDumpQueue.put(elementList, index);
	}

	public void notifyOptionAdded(String optionId, OptionMenuOptionElement option) {
		if (!usedOptions.contains(optionId)) {
			usedOptionElements.add(option);
			usedOptions.add(optionId);
		}

		unusedOptions.remove(optionId);
	}
}

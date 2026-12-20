package me.flashyreese.mods.reeses_sodium_options.client.gui.frame.option;

import com.dhj.actinium.gui.rso.compat.Component;
import dhj.embeddedt.embeddium.api.options.OptionIdentifier;
import dhj.embeddedt.embeddium.api.options.structure.Option;
import dhj.embeddedt.embeddium.api.options.structure.OptionGroup;
import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import dhj.embeddedt.embeddium.impl.gui.framework.TextComponent;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import me.flashyreese.mods.reeses_sodium_options.client.gui.state.SearchResultEntry;
import me.flashyreese.mods.reeses_sodium_options.client.gui.state.SearchResultOrder;
import net.minecraft.util.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class PageLayout {
    static final int ROW_HEIGHT = 18;

    private static final int GROUP_PADDING = 4;

    private final List<Row> rows;
    private final int contentHeight;

    private PageLayout(List<Row> rows, int contentHeight) {
        this.rows = List.copyOf(rows);
        this.contentHeight = contentHeight;
    }

    static PageLayout create(OptionPage page, boolean filterResults, List<SearchResultEntry> results, SearchResultOrder resultOrder, boolean hideDisabledOptions, boolean collapsible, Set<ResourceLocation> collapsedGroups) {
        if (filterResults) {
            return createSearchLayout(buildSearchEntries(page, results, resultOrder, hideDisabledOptions));
        }

        return createPageLayout(page, hideDisabledOptions, collapsible, collapsedGroups, matchingOptions(results));
    }

    List<Row> rows() {
        return this.rows;
    }

    int contentHeight() {
        return this.contentHeight;
    }

    private static PageLayout createSearchLayout(ObjectArrayList<SearchEntry> searchEntries) {
        List<Row> rows = new ObjectArrayList<>();
        int y = 0;
        OptionGroup lastGroup = null;

        final var entryCount = searchEntries.size();
        final Object[] entryArray = searchEntries.elements();
        for (int i = 0; i < entryCount; i++) {
            SearchEntry entry = (SearchEntry) entryArray[i];
            OptionGroup group = entry.group();

            if (group != lastGroup) {
                if (lastGroup != null) {
                    y += GROUP_PADDING;
                }

                if (hasLabel(group)) {
                    int labelY = y + GROUP_PADDING;
                    rows.add(new LabelRow(group, Component.fromEmbeddium(group.getName()), labelY, null, false));
                    y = labelY + ROW_HEIGHT;
                }

                lastGroup = group;
            }

            rows.add(new OptionRow(group, entry.option(), y));
            y += ROW_HEIGHT;
        }

        y += GROUP_PADDING;

        return new PageLayout(rows, y);
    }

    private static PageLayout createPageLayout(OptionPage page, boolean hideDisabledOptions, boolean collapsible,
                                               Set<ResourceLocation> collapsedGroups, Set<Option<?>> matches) {
        List<Row> rows = new ObjectArrayList<>();
        ObjectArrayList<VisibleGroup> groups = visibleGroups(page.getGroups(), hideDisabledOptions);
        int y = 0;

        final var size = groups.size();
        final Object[] array = groups.elements();
        for (int i = 0; i < size; i++) {
            VisibleGroup visibleGroup = (VisibleGroup) array[i];
            OptionGroup group = visibleGroup.group();

            // Search navigation needs a layout row for every visible match.
            boolean canCollapse = collapsible && Collections.disjoint(matches, visibleGroup.options());
            ResourceLocation collapseKey = canCollapse ? groupCollapseKey(group) : null;
            boolean collapsed = collapseKey != null && collapsedGroups.contains(collapseKey);

            if (hasLabel(group)) {
                int labelY = y + (i == 0 ? 0 : GROUP_PADDING);
                rows.add(new LabelRow(group, Component.fromEmbeddium(group.getName()), labelY, collapseKey, collapsed));
                y = labelY + ROW_HEIGHT;
            }

            if (!collapsed) {
                for (Option<?> option : visibleGroup.options()) {
                    rows.add(new OptionRow(group, option, y));
                    y += ROW_HEIGHT;
                }
            }

            if (i < size - 1) {
                y += GROUP_PADDING;
            }
        }

        return new PageLayout(rows, y);
    }

    private static ObjectArrayList<VisibleGroup> visibleGroups(List<OptionGroup> groups, boolean hideDisabledOptions) {
        if (!hideDisabledOptions) {
            ObjectArrayList<VisibleGroup> visibleGroups = new ObjectArrayList<>(groups.size());
            for (OptionGroup group : groups) {
                visibleGroups.add(new VisibleGroup(group, group.getOptions()));
            }
            return visibleGroups;
        }

        ObjectArrayList<VisibleGroup> visibleGroups = new ObjectArrayList<>();
        for (OptionGroup group : groups) {
            List<Option<?>> options = group.getOptions()
                    .stream()
                    .filter(Option::isAvailable)
                    .toList();

            if (!options.isEmpty()) {
                visibleGroups.add(new VisibleGroup(group, options));
            }
        }

        return visibleGroups;
    }

    private static @Nullable ResourceLocation groupCollapseKey(OptionGroup group) {
        for (Option<?> option : group.getOptions()) {
            ResourceLocation id = optionId(option);
            if (id != null) {
                return id;
            }
        }

        return null;
    }

    /** Returns the embeddium OptionIdentifier as a 1.12.2 ResourceLocation, or null. */
    static @Nullable ResourceLocation optionId(Option<?> option) {
        OptionIdentifier<?> id = option.getId();
        if (id == null || id.getModId().isBlank() || id.getPath().isBlank()) {
            return null;
        }
        return new ResourceLocation(id.getModId(), id.getPath());
    }

    private static boolean hasLabel(OptionGroup group) {
        TextComponent name = group.getName();
        return name != null && !name.toString().isEmpty();
    }

    private static ObjectArrayList<SearchEntry> buildSearchEntries(OptionPage page, List<SearchResultEntry> results, SearchResultOrder resultOrder, boolean hideDisabledOptions) {
        if (results.isEmpty()) {
            return new ObjectArrayList<>();
        }

        return switch (resultOrder) {
            case PAGE_DISPLAY -> buildSearchEntriesInPageOrder(page, results, hideDisabledOptions);
            case RANKED -> buildSearchEntriesInResultOrder(page, results, hideDisabledOptions);
        };
    }

    private static Set<Option<?>> matchingOptions(List<SearchResultEntry> results) {
        if (results.isEmpty()) {
            return Set.of();
        }
        Set<Option<?>> resultOptions = new ReferenceOpenHashSet<>();
        for (SearchResultEntry result : results) {
            resultOptions.add(result.option());
        }
        return resultOptions;
    }

    private static ObjectArrayList<SearchEntry> buildSearchEntriesInPageOrder(OptionPage page, List<SearchResultEntry> results, boolean hideDisabledOptions) {
        Set<Option<?>> resultOptions = matchingOptions(results);
        ObjectArrayList<SearchEntry> entries = new ObjectArrayList<>();
        for (OptionGroup group : page.getGroups()) {
            for (Option<?> option : group.getOptions()) {
                if (resultOptions.contains(option) && shouldShowOption(option, hideDisabledOptions)) {
                    entries.add(new SearchEntry(group, option));
                }
            }
        }

        return entries;
    }

    private static ObjectArrayList<SearchEntry> buildSearchEntriesInResultOrder(OptionPage page, List<SearchResultEntry> results, boolean hideDisabledOptions) {
        Map<Option<?>, SearchEntry> entriesByOption = new Reference2ObjectOpenHashMap<>();
        for (OptionGroup group : page.getGroups()) {
            for (Option<?> option : group.getOptions()) {
                if (shouldShowOption(option, hideDisabledOptions)) {
                    entriesByOption.put(option, new SearchEntry(group, option));
                }
            }
        }

        ObjectArrayList<SearchEntry> ordered = new ObjectArrayList<>(results.size());
        final var resultSize = results.size();
        final Object[] resultArray = results instanceof ObjectArrayList<?> list ? list.elements() : null;
        for (int resultIndex = 0; resultIndex < resultSize; resultIndex++) {
            SearchResultEntry result = resultArray == null ? results.get(resultIndex) : (SearchResultEntry) resultArray[resultIndex];
            SearchEntry entry = entriesByOption.get(result.option());
            if (entry != null) {
                ordered.add(entry);
            }
        }

        return ordered;
    }

    private static boolean shouldShowOption(Option<?> option, boolean hideDisabledOptions) {
        return !hideDisabledOptions || option.isAvailable();
    }

    interface Row {
        int y();
    }

    record LabelRow(OptionGroup group, Component text, int y, @Nullable ResourceLocation collapseKey, boolean collapsed) implements Row {
        boolean collapsible() {
            return this.collapseKey != null;
        }
    }

    record OptionRow(OptionGroup group, Option<?> option, int y) implements Row {
    }

    private record SearchEntry(OptionGroup group, Option<?> option) {
    }

    private record VisibleGroup(OptionGroup group, List<Option<?>> options) {
    }
}

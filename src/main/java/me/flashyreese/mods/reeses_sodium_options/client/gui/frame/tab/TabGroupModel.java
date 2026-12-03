package me.flashyreese.mods.reeses_sodium_options.client.gui.frame.tab;

import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.flashyreese.mods.reeses_sodium_options.client.config.ReeseSodiumOptionsConfig;
import me.flashyreese.mods.reeses_sodium_options.client.gui.state.Holder;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;

final class TabGroupModel {
    private final List<TabGroup> groups;
    private final Holder<String> selectedGroup;
    private final Set<String> manuallyCollapsedGroups;

    TabGroupModel(ObjectArrayList<Tab<?>> tabs, Holder<String> selectedGroup, Set<String> manuallyCollapsedGroups) {
        this.groups = buildGroups(tabs);
        this.selectedGroup = selectedGroup;
        this.manuallyCollapsedGroups = manuallyCollapsedGroups;
    }

    List<TabGroup> groups() {
        return this.groups;
    }

    private static List<TabGroup> buildGroups(ObjectArrayList<Tab<?>> tabs) {
        Map<String, TabGroup> tabGroups = new Object2ObjectLinkedOpenHashMap<>();
        final var tabCount = tabs.size();
        final Object[] tabArray = tabs.elements();
        for (int i = 0; i < tabCount; i++) {
            Tab<?> tab = (Tab<?>) tabArray[i];
            String id = tab.getModOptions().configId();
            tabGroups.computeIfAbsent(id, ignored -> new TabGroup(id, tab.getModOptions(), new ObjectArrayList<>())).tabs().add(tab);
        }

        return List.copyOf(tabGroups.values());
    }

    int visibleHeight(List<TabGroup> groups) {
        if (groups.isEmpty()) {
            return 0;
        }

        return groups.stream()
                .mapToInt(this::visibleGroupHeight)
                .sum() + this.headerPadding(groups);
    }

    ReeseSodiumOptionsConfig.TabHeaderCollapseMode collapseMode() {
        return ReeseSodiumOptionsConfig.config().getTabHeaderCollapseMode();
    }

    boolean shouldShowHeaders() {
        return this.collapseMode() != ReeseSodiumOptionsConfig.TabHeaderCollapseMode.ALL_EXPANDED || ReeseSodiumOptionsConfig.config().isTabHeaders();
    }

    boolean shouldCollapseSinglePageGroups() {
        return ReeseSodiumOptionsConfig.config().isCollapseSinglePageGroups();
    }

    int headerHeight() {
        return ReeseSodiumOptionsConfig.config().isTabHeaderVersionLabels() ? TabFrame.TAB_HEADER_VERSION_HEIGHT : TabFrame.TAB_HEADER_HEIGHT;
    }

    boolean isSinglePageGroupCollapsed(TabGroup group) {
        return group.tabs().size() == 1 && this.shouldCollapseSinglePageGroups();
    }

    boolean isGroupExpanded(TabGroup group) {
        return switch (this.collapseMode()) {
            case SELECTED_GROUP -> group.id().equals(this.selectedGroup.get());
            case ALL_EXPANDED -> true;
            case MANUAL -> !this.manuallyCollapsedGroups.contains(group.id());
        };
    }

    boolean shouldShowTabs(TabGroup group) {
        return this.isGroupExpanded(group) && !this.isSinglePageGroupCollapsed(group);
    }

    boolean isHeaderSelected(TabGroup group, @Nullable Tab<?> selectedTab) {
        return !this.shouldShowTabs(group) && selectedTab != null && group.tabs().contains(selectedTab);
    }

    void selectGroup(TabGroup group) {
        this.selectedGroup.set(group.id());
    }

    void selectGroupFor(@Nullable Tab<?> selectedTab) {
        if (selectedTab != null && this.collapseMode() == ReeseSodiumOptionsConfig.TabHeaderCollapseMode.SELECTED_GROUP) {
            this.selectedGroup.set(selectedTab.getModOptions().configId());
        }
    }

    void toggleManualGroup(TabGroup group) {
        if (!this.manuallyCollapsedGroups.remove(group.id())) {
            this.manuallyCollapsedGroups.add(group.id());
        }
    }

    void showRestoredSelectedTab(Tab<?> tab) {
        for (TabGroup group : this.groups()) {
            if (group.id().equals(tab.getModOptions().configId())) {
                switch (this.collapseMode()) {
                    case SELECTED_GROUP -> this.selectedGroup.set(group.id());
                    case MANUAL -> this.manuallyCollapsedGroups.remove(group.id());
                    case ALL_EXPANDED -> {
                    }
                }
            }
        }
    }

    private int visibleGroupHeight(TabGroup group) {
        if (!this.shouldShowHeaders()) {
            return group.tabs().size() * TabFrame.TAB_HEIGHT;
        }

        return this.headerHeight() + (this.shouldShowTabs(group) ? group.tabs().size() * TabFrame.TAB_HEIGHT : 0);
    }

    private int headerPadding(List<TabGroup> groups) {
        return this.shouldShowHeaders() ? (groups.size() - 1) * TabFrame.TAB_HEADER_PADDING : 0;
    }
}

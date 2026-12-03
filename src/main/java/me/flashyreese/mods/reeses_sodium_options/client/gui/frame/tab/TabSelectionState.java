package me.flashyreese.mods.reeses_sodium_options.client.gui.frame.tab;

import com.dhj.actinium.gui.rso.compat.GuiEventListener;
import dhj.embeddedt.embeddium.api.options.structure.ExternalPage;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.flashyreese.mods.reeses_sodium_options.client.gui.frame.AbstractFrame;
import me.flashyreese.mods.reeses_sodium_options.client.gui.frame.ScrollableFrame;
import me.flashyreese.mods.reeses_sodium_options.client.gui.frame.option.OptionRow;
import me.flashyreese.mods.reeses_sodium_options.client.gui.layout.LayoutBounds;
import me.flashyreese.mods.reeses_sodium_options.client.gui.state.Holder;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.util.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class TabSelectionState {
    private final ObjectArrayList<Tab<?>> tabs;
    private final Holder<String> persistedTabKey;
    private final GuiScreen screen;
    private final Map<Tab<?>, AbstractFrame> framesByTab = new Object2ObjectOpenHashMap<>();
    private @Nullable Tab<?> selectedTab;
    private @Nullable AbstractFrame selectedFrame;

    TabSelectionState(ObjectArrayList<Tab<?>> tabs, Holder<String> persistedTabKey, GuiScreen screen) {
        this.tabs = tabs;
        this.persistedTabKey = persistedTabKey;
        this.screen = screen;
    }

    void restorePersistedTab(Consumer<Tab<?>> restoredTabConsumer) {
        if (this.persistedTabKey.get() == null) {
            return;
        }

        this.selectedTab = null;
        final var tabCount = this.tabs.size();
        final Object[] tabArray = this.tabs.elements();
        for (int i = 0; i < tabCount; i++) {
            Tab<?> tab = (Tab<?>) tabArray[i];
            if (getTabKey(tab).equals(this.persistedTabKey.get())) {
                this.selectedTab = tab;
                break;
            }
        }
        if (this.selectedTab != null) {
            restoredTabConsumer.accept(this.selectedTab);
        }
    }

    void ensureSelectedTab(Consumer<Tab<?>> selectedTabConsumer) {
        if (this.selectedTab != null || this.tabs.isEmpty()) {
            return;
        }

        this.selectedTab = this.tabs.get(0);
        if (this.selectedTab != null) {
            selectedTabConsumer.accept(this.selectedTab);
        }
    }

    void setSelectedTab(@Nullable Tab<?> tab) {
        this.selectedTab = tab;
    }

    void activateSelectedTab() {
        if (this.selectedTab != null) {
            if (this.selectedTab.getPage() instanceof ExternalPage externalPage) {
                externalPage.getScreenConsumer().accept(this.screen);
            } else {
                this.persistedTabKey.set(getTabKey(this.selectedTab));
            }
        }
    }

    void warmInactiveFrames(LayoutBounds frameSection) {
        final var tabCount = this.tabs.size();
        final Object[] tabArray = this.tabs.elements();
        for (int i = 0; i < tabCount; i++) {
            Tab<?> tab = (Tab<?>) tabArray[i];
            if (this.selectedTab != null && this.selectedTab != tab) {
                this.frameFor(tab, frameSection);
            }
        }
    }

    void refreshFrames(LayoutBounds frameSection) {
        final var tabCount = this.tabs.size();
        final Object[] tabArray = this.tabs.elements();
        for (int i = 0; i < tabCount; i++) {
            Tab<?> tab = (Tab<?>) tabArray[i];
            AbstractFrame frame = this.frameFor(tab, frameSection);
            if (frame != null) {
                frame.rebuildFrameContent();
            }
        }
    }

    void rebuildSelectedFrame(LayoutBounds frameSection, List<GuiEventListener> children) {
        if (this.selectedTab == null) {
            this.selectedFrame = null;
            return;
        }

        AbstractFrame frame = this.frameFor(this.selectedTab, frameSection);
        if (frame != null) {
            this.selectedFrame = frame;
            frame.buildFrame();
            children.add(frame);
        }
    }

    @Nullable
    Tab<?> selectedTab() {
        return this.selectedTab;
    }

    @Nullable
    AbstractFrame selectedFrame() {
        return this.selectedFrame;
    }

    @Nullable
    String selectedTabKey() {
        return this.selectedTab == null ? null : getTabKey(this.selectedTab);
    }

    @Nullable
    OptionRow findSelectedOptionRow(ResourceLocation optionId) {
        if (this.selectedFrame == null) {
            return null;
        }

        return this.selectedFrame.findFirstOptionRow(control -> {
            String id = control.getOption().rso$getId();
            return id != null && !id.isEmpty() && optionId.equals(new ResourceLocation(id));
        });
    }

    @Nullable
    OptionRow findFirstSelectedOptionRow() {
        if (this.selectedFrame instanceof ScrollableFrame scrollableFrame) {
            return scrollableFrame.findFirstOptionRow();
        }

        return this.selectedFrame == null ? null : this.selectedFrame.findFirstOptionRow(control -> true);
    }

    @Nullable
    OptionRow findLastSelectedOptionRow() {
        if (this.selectedFrame instanceof ScrollableFrame scrollableFrame) {
            return scrollableFrame.findLastOptionRow();
        }

        return this.selectedFrame == null ? null : this.selectedFrame.findLastOptionRow(control -> true);
    }

    @Nullable
    OptionRow findFirstVisibleSelectedOptionRow() {
        if (this.selectedFrame instanceof ScrollableFrame scrollableFrame) {
            return scrollableFrame.findFirstVisibleOptionRow();
        }

        return this.findFirstSelectedOptionRow();
    }

    @Nullable
    OptionRow findLastVisibleSelectedOptionRow() {
        if (this.selectedFrame instanceof ScrollableFrame scrollableFrame) {
            return scrollableFrame.findLastVisibleOptionRow();
        }

        return this.findLastSelectedOptionRow();
    }

    boolean scrollSelectedPageToStart() {
        return this.selectedFrame instanceof ScrollableFrame scrollableFrame && scrollableFrame.scrollToStart();
    }

    boolean scrollSelectedPageToEnd() {
        return this.selectedFrame instanceof ScrollableFrame scrollableFrame && scrollableFrame.scrollToEnd();
    }

    boolean scrollSelectedPage(int direction) {
        return this.selectedFrame instanceof ScrollableFrame scrollableFrame && scrollableFrame.scrollPage(direction);
    }

    private static String getTabKey(Tab<?> tab) {
        return tab.key();
    }

    private @Nullable AbstractFrame frameFor(Tab<?> tab, LayoutBounds frameSection) {
        AbstractFrame frame = this.framesByTab.get(tab);
        if (frame == null) {
            frame = tab.getFrameFunction().apply(frameSection);
            if (frame != null) {
                this.framesByTab.put(tab, frame);
            }
        }

        return frame;
    }
}

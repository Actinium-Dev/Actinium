package com.dhj.actinium.compat.sodium;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import dhj.embeddedt.embeddium.api.options.structure.Option;
import dhj.embeddedt.embeddium.api.options.structure.OptionFlag;
import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import dhj.embeddedt.embeddium.api.options.structure.OptionStorage;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import me.flashyreese.mods.reeses_sodium_options.client.config.ReeseSodiumOptionsConfigEntryPoint;
import me.flashyreese.mods.reeses_sodium_options.client.gui.option.FmlRsoModMetadataResolver;
import me.flashyreese.mods.reeses_sodium_options.client.gui.option.RsoModMetadataResolver;
import me.flashyreese.mods.reeses_sodium_options.client.gui.option.RsoModOptions;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Actinium's own option host: collects all embeddium {@link OptionPage}s
 * (built-in Actinium pages, the RSO config page, Iris pages and third-party
 * event contributions), groups them by modId into {@link RsoModOptions}
 * views, and coordinates apply/undo and flag side effects. No Sodium config
 * model is involved.
 */
public final class ActiniumOptionHost {
    private static final Logger LOGGER = LogManager.getLogger("Actinium-OptionHost");
    private static final class SharedHolder {
        private static final ActiniumOptionHost INSTANCE = new ActiniumOptionHost(
                new ActiniumApplyActionsImpl(Minecraft.getMinecraft()),
                FmlRsoModMetadataResolver.forClient(Minecraft.getMinecraft().getResourceManager()));
    }

    private final ActiniumApplyActions applyActions;
    private final RsoModMetadataResolver metadataResolver;
    private List<RsoModOptions> modOptions;

    private ActiniumOptionHost(ActiniumApplyActions applyActions, RsoModMetadataResolver metadataResolver) {
        this.applyActions = applyActions;
        this.metadataResolver = metadataResolver;
    }

    /** Returns the process-wide host (pages are collected and frozen on first access). */
    public static ActiniumOptionHost shared() {
        return SharedHolder.INSTANCE;
    }

    /** Test entry point for injecting action and metadata boundaries. */
    public static ActiniumOptionHost create(ActiniumApplyActions applyActions, RsoModMetadataResolver metadataResolver) {
        return new ActiniumOptionHost(applyActions, metadataResolver);
    }

    /** Collects and groups all option pages (lazy, one-time). */
    public synchronized List<RsoModOptions> modOptions() {
        if (this.modOptions == null) {
            this.modOptions = this.collect();
        }
        return this.modOptions;
    }

    private List<RsoModOptions> collect() {
        ObjectArrayList<OptionPage> pages = new ObjectArrayList<>();
        pages.addAll(ActiniumOptionPages.builtInPages());
        pages.add(ReeseSodiumOptionsConfigEntryPoint.createOptionsPage());
        pages.addAll(VideoSettingsOptionPages.createPages());
        OptionGUIConstructionBridge.collectExtensions(pages);
        Object2ObjectLinkedOpenHashMap<String, List<OptionPage>> byMod = new Object2ObjectLinkedOpenHashMap<>();
        final var pageTraversalSize = pages.size();
        final Object[] pageTraversalArray = pages.elements();
        for (int pageTraversalIndex = 0; pageTraversalIndex < pageTraversalSize; pageTraversalIndex++) {
            OptionPage page = (OptionPage) pageTraversalArray[pageTraversalIndex];
            String modId = page.getId().getModId();
            if (modId == null || modId.isBlank()) {
                throw new IllegalArgumentException("Option page has a blank namespace: " + page.getId());
            }
            byMod.computeIfAbsent(modId, ignored -> new ObjectArrayList<>()).add(page);
        }
        ObjectArrayList<RsoModOptions> result = new ObjectArrayList<>();
        for (var iterator = FastutilIterators.fastIterator(byMod); iterator.hasNext(); ) {
            var entry = iterator.next();
            result.add(RsoModOptions.create(entry.getKey(),
                    this.metadataResolver.resolve(entry.getKey()), entry.getValue()));
        }
        final var resultSize = result.size();
        final Object[] resultArray = result.elements();
        List<String> configIds = new ObjectArrayList<>(resultSize);
        for (int i = 0; i < resultSize; i++) {
            configIds.add(((RsoModOptions) resultArray[i]).configId());
        }
        LOGGER.info("Collected {} option page groups: {}", resultSize, configIds);
        return List.copyOf(result);
    }

    /** Applies all pending changes and triggers de-duplicated flag side effects. */
    public void applyChanges() {
        Set<OptionFlag> flags = EnumSet.noneOf(OptionFlag.class);
        Set<OptionStorage<?>> dirtyStorages = new ObjectOpenHashSet<>();
        final var pages = this.allPages();
        final var pageCount = pages.size();
        final Object[] pageArray = pages.elements();
        for (int i = 0; i < pageCount; i++) {
            OptionPage page = (OptionPage) pageArray[i];
            for (Option<?> option : page.getOptions()) {
                if (option.hasChanged()) {
                    option.applyChanges();
                    flags.addAll(option.getFlags());
                    dirtyStorages.add(option.getStorage());
                }
            }
        }
        for (OptionStorage<?> storage : dirtyStorages) {
            storage.save(flags);
        }
        this.applyFlagSideEffects(flags);
    }

    /** Discards all pending changes (back to the applied baseline). */
    public void undoChanges() {
        final var pages = this.allPages();
        final var pageCount = pages.size();
        final Object[] pageArray = pages.elements();
        for (int i = 0; i < pageCount; i++) {
            OptionPage page = (OptionPage) pageArray[i];
            for (Option<?> option : page.getOptions()) {
                if (option.hasChanged()) {
                    option.reset();
                }
            }
        }
    }

    /** Returns whether any pending changes exist. */
    public boolean hasPendingChanges() {
        final var pages = this.allPages();
        final var pageCount = pages.size();
        final Object[] pageArray = pages.elements();
        for (int i = 0; i < pageCount; i++) {
            OptionPage page = (OptionPage) pageArray[i];
            for (Option<?> option : page.getOptions()) {
                if (option.hasChanged()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Restores every option to its declared default (pending state). */
    public void resetToDefaults() {
        final var pages = this.allPages();
        final var pageCount = pages.size();
        final Object[] pageArray = pages.elements();
        for (int i = 0; i < pageCount; i++) {
            OptionPage page = (OptionPage) pageArray[i];
            for (Option<?> option : page.getOptions()) {
                option.resetToDefault();
            }
        }
    }

    private ObjectArrayList<OptionPage> allPages() {
        ObjectArrayList<OptionPage> pages = new ObjectArrayList<>();
        for (RsoModOptions options : this.modOptions()) {
            options.unwrapPages(pages);
        }
        return pages;
    }

    private void applyFlagSideEffects(Set<OptionFlag> flags) {
        if (flags.contains(OptionFlag.REQUIRES_RENDERER_RELOAD)) {
            this.applyActions.reloadRenderer(flags.contains(OptionFlag.REQUIRES_SHADER_PIPELINE_RELOAD));
        } else if (flags.contains(OptionFlag.REQUIRES_RENDERER_UPDATE)) {
            this.applyActions.updateRenderer();
        }
        if (flags.contains(OptionFlag.REQUIRES_ASSET_RELOAD)) {
            this.applyActions.reloadAssets();
        }
        if (flags.contains(OptionFlag.REQUIRES_GAME_RESTART)) {
            this.applyActions.showRestartRequired();
        }
    }
}

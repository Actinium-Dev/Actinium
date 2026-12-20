package me.flashyreese.mods.reeses_sodium_options.client.gui.frame.option;

import dhj.embeddedt.embeddium.api.options.control.TickBoxControl;
import dhj.embeddedt.embeddium.api.options.structure.Option;
import dhj.embeddedt.embeddium.api.options.structure.OptionGroup;
import dhj.embeddedt.embeddium.api.options.structure.OptionImpl;
import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import dhj.embeddedt.embeddium.api.options.structure.StandardOptions;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.gui.framework.TextComponent;
import me.flashyreese.mods.reeses_sodium_options.client.gui.state.SearchResultEntry;
import me.flashyreese.mods.reeses_sodium_options.client.gui.state.SearchResultOrder;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PageLayoutTest {
    @Test
    void unfilteredSearchTemporarilyExpandsOnlyGroupsWithMatches() {
        OptionPage page = performancePage();
        OptionGroup updates = page.getGroups().getFirst();
        OptionGroup culling = page.getGroups().getLast();
        Option<?> match = culling.getOptions().getLast();
        var collapsed = Set.of(PageLayout.optionId(updates.getOptions().getFirst()),
                PageLayout.optionId(culling.getOptions().getFirst()));
        var result = new SearchResultEntry(page.getName().toString(), PageLayout.optionId(match), match);

        PageLayout searching = PageLayout.create(page, false, List.of(result), SearchResultOrder.DEFAULT,
                false, true, collapsed);
        assertEquals(List.of(true, false), collapsedStates(searching));
        assertEquals(culling.getOptions(), searching.rows().stream()
                .filter(PageLayout.OptionRow.class::isInstance)
                .map(PageLayout.OptionRow.class::cast)
                .map(PageLayout.OptionRow::option)
                .toList());

        PageLayout cleared = PageLayout.create(page, false, List.of(), SearchResultOrder.DEFAULT,
                false, true, collapsed);
        assertEquals(List.of(true, true), collapsedStates(cleared));
        assertEquals(page.getGroups().size(), cleared.rows().size());
    }

    private static List<Boolean> collapsedStates(PageLayout layout) {
        return layout.rows().stream()
                .filter(PageLayout.LabelRow.class::isInstance)
                .map(PageLayout.LabelRow.class::cast)
                .map(PageLayout.LabelRow::collapsed)
                .toList();
    }

    private static OptionPage performancePage() {
        // CommonOptionPages.performance queries vertex pulling support on the active GL context.
        SodiumGameOptions options = new SodiumGameOptions();
        OptionGroup updates = OptionGroup.createBuilder()
                .setId(StandardOptions.Group.CHUNK_UPDATES)
                .setName(TextComponent.literal("Chunk updates"))
                .add(OptionImpl.createBuilder(boolean.class, options)
                        .setId(StandardOptions.Option.DEFFER_CHUNK_UPDATES.cast())
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.performance.alwaysDeferChunkUpdates = value,
                                opts -> opts.performance.alwaysDeferChunkUpdates)
                        .build())
                .build();
        OptionGroup culling = OptionGroup.createBuilder()
                .setId(StandardOptions.Group.RENDERING_CULLING)
                .setName(TextComponent.literal("Rendering culling"))
                .add(OptionImpl.createBuilder(boolean.class, options)
                        .setId(StandardOptions.Option.BLOCK_FACE_CULLING.cast())
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.performance.useBlockFaceCulling = value,
                                opts -> opts.performance.useBlockFaceCulling)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, options)
                        .setId(StandardOptions.Option.FOG_OCCLUSION.cast())
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.performance.useFogOcclusion = value,
                                opts -> opts.performance.useFogOcclusion)
                        .build())
                .build();
        return new OptionPage(StandardOptions.Pages.PERFORMANCE, TextComponent.literal("Performance"),
                List.of(updates, culling));
    }
}

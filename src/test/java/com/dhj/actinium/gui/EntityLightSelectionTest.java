package com.dhj.actinium.gui;

import com.dhj.actinium.gui.EntityLightSelection.Entry;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EntityLightSelectionTest {
    private final Entry item = new Entry(new ResourceLocation("minecraft:item"), "掉落物", "EntityItem");
    private final Entry frame = new Entry(new ResourceLocation("minecraft:item_frame"), "物品展示框", "EntityItemFrame");
    private final Entry modFrame = new Entry(new ResourceLocation("example:frame"), "Glowing Frame", "GlowFrame");
    private final EntityLightSelection selection = new EntityLightSelection(
            List.of(item, frame, modFrame), Set.of(frame.id(), "absent:light"));

    @Test
    void combinesModPrefixesStateAndSearchTerms() {
        assertEquals(List.of(frame), selection.matching("  @Mine  展示   $OFF  "));
        assertEquals(List.of(item), selection.matching("EntityItem $on"));
        assertEquals(List.of(modFrame), selection.matching("frame  GLOWING"));
        assertEquals(List.of(frame, modFrame), selection.matching("@mine @ex frame $on $off"));
        assertEquals(List.of(), selection.matching("@craft"));
    }

    @Test
    void batchEditsAffectOnlyMatchesAndRefreshStateFilters() {
        selection.setEnabled(selection.matching("@minecraft $on"), false);
        assertEquals(List.of(item, frame), selection.matching("$off"));
        assertEquals(List.of(modFrame), selection.matching("$on"));
        selection.setEnabled(selection.matching("minecraft:item_frame"), true);
        assertEquals(List.of(item), selection.matching("$off"));
        selection.setEnabled(selection.matching(""), true);
        assertEquals(Set.of("absent:light"), selection.disabledIds());
    }
}

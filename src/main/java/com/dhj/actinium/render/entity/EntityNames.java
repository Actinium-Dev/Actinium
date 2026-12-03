package com.dhj.actinium.render.entity;

import com.dhj.actinium.mixinterface.vintage.core.EntityNameTranslationAccess;
import com.dhj.actinium.util.text.FormattingCodes;
import net.minecraft.entity.Entity;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.EntityRegistry;

import javax.annotation.Nullable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Reuses default translations while preserving virtual custom-name getters. */
public final class EntityNames {
    private static final ConcurrentMap<String, String> TRANSLATION_KEYS = new ConcurrentHashMap<>();
    private static final EntityNameTranslation GENERIC = EntityNameTranslation.create();
    private static volatile long translationGeneration;

    private EntityNames() {}

    /** Resolves custom names immediately and reuses the current registered type's translation. */
    public static String getName(Entity entity) {
        if (entity.hasCustomName()) return entity.getCustomNameTag();
        final EntityEntry entry = EntityRegistry.getEntry(entity.getClass());
        return entry == null ? GENERIC.get("generic") : ((EntityNameTranslationAccess) entry).actinium$getTranslatedName();
    }

    /**
     * Rejects ordinary unpointed nameplates before team and visibility lookups.
     */
    public static boolean hasNameplateCandidate(Entity entity, Entity pointedEntity) {
        return entity.getAlwaysRenderNameTagForRender() || entity == pointedEntity && entity.hasCustomName();
    }

    /** Invalidates resolved defaults after the language singleton changes. */
    public static synchronized void invalidateTranslations() {
        translationGeneration++;
    }

    static long translationGeneration() {
        return translationGeneration;
    }

    /** Supplies only the names consumed by vanilla's upside-down comparison. */
    @Nullable
    public static String rotationName(@Nullable String name) {
        if (FormattingCodes.equalsStripped(name, "Dinnerbone")) return "Dinnerbone";
        if (FormattingCodes.equalsStripped(name, "Grumm")) return "Grumm";
        return null;
    }

    static String translationKey(@Nullable String registeredName) {
        final String name = registeredName == null ? "generic" : registeredName;
        final String cached = TRANSLATION_KEYS.get(name);
        if (cached != null) return cached;
        final String key = "entity." + name + ".name";
        final String previous = TRANSLATION_KEYS.putIfAbsent(name, key);
        return previous == null ? key : previous;
    }
}

package com.dhj.actinium.render.entity;

import com.dhj.actinium.mixinterface.vintage.core.EntityNameTranslationAccess;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.text.translation.LanguageMap;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.registries.GameData;

import java.util.Map;
import java.util.Objects;

/** Runs mutable registry and language scenarios outside the shared test JVM. */
public final class EntityNamesProbe {
    private EntityNamesProbe() {}

    public static void main(String[] arguments) {
        Bootstrap.register();
        final ProbeEntity entity = new ProbeEntity(null);
        replaceLanguage(Map.of("entity.generic.name", "Generic one"));
        equal(entity.getName(), EntityNames.getName(entity));

        final EntityBoat boat = new EntityBoat(null);
        final String boatType = EntityList.getEntityString(boat);
        if (boatType == null) throw new AssertionError("vanilla boat registration is missing");
        GameData.getEntityClassMap().put(EntityBoat.class, new TranslatedEntry(EntityBoat.class, boatType));
        replaceLanguage(Map.of("entity.generic.name", "Generic one", "entity." + boatType + ".name", "Boat one"));
        equal(boat.getName(), EntityNames.getName(boat));

        entity.custom = true;
        entity.customName = "\u00a7aDinnerbone";
        entity.resetCounts();
        final String custom = entity.getName();
        equal(1, entity.flagQueries);
        equal(1, entity.customQueries);
        entity.resetCounts();
        equal(custom, EntityNames.getName(entity));
        equal(1, entity.flagQueries);
        equal(1, entity.customQueries);
        entity.custom = false;

        final TranslatedEntry registered = new TranslatedEntry(ProbeEntity.class, "actinium.probe");
        GameData.getEntityClassMap().put(ProbeEntity.class, registered);
        replaceLanguage(Map.of("entity.actinium.probe.name", "Registered one"));
        equal("Registered one", entity.getName());
        equal(entity.getName(), EntityNames.getName(entity));
        final String cachedKey = EntityNames.translationKey("actinium.probe");

        LanguageMap.replaceWith(Map.of("entity.actinium.probe.name", new String("Registered two")));
        equal("Registered one", EntityNames.getName(entity));
        EntityNames.invalidateTranslations();
        equal("Registered two", EntityNames.getName(entity));
        equal(entity.getName(), EntityNames.getName(entity));
        if (cachedKey != EntityNames.translationKey("actinium.probe")) throw new AssertionError("language change replaced the key");

        GameData.getEntityClassMap().put(ProbeEntity.class, new TranslatedEntry(ProbeEntity.class, "actinium.renamed"));
        replaceLanguage(Map.of("entity.actinium.renamed.name", "Renamed type"));
        equal("Renamed type", EntityNames.getName(entity));
        equal(entity.getName(), EntityNames.getName(entity));

        final OptimizedEntity optimized = new OptimizedEntity();
        optimized.custom = true;
        optimized.customName = "Custom virtual name";
        equal("Custom virtual name", optimized.getName());
        final OverrideEntity overridden = new OverrideEntity();
        equal("Subclass name", overridden.getName());
        equal(0, overridden.flagQueries);

        overridden.name = "\u00a7aDinnerbone";
        equal("Dinnerbone", EntityNames.rotationName(overridden.getName()));
        overridden.name = "Grumm\u00a7R";
        equal("Grumm", EntityNames.rotationName(overridden.getName()));
        overridden.name = "Ordinary name";
        equal(null, EntityNames.rotationName(overridden.getName()));
        equal(0, overridden.flagQueries);
    }

    private static void replaceLanguage(Map<String, String> translations) {
        LanguageMap.replaceWith(translations);
        EntityNames.invalidateTranslations();
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected=" + expected + ", actual=" + actual);
    }

    public static class ProbeEntity extends Entity {
        boolean custom;
        String customName;
        int flagQueries;
        int customQueries;

        public ProbeEntity(World world) { super(world); }

        @Override
        public boolean hasCustomName() {
            flagQueries++;
            return custom;
        }

        @Override
        public String getCustomNameTag() {
            customQueries++;
            return customName;
        }

        void resetCounts() {
            flagQueries = 0;
            customQueries = 0;
        }

        @Override
        protected void entityInit() {}

        @Override
        protected void readEntityFromNBT(NBTTagCompound compound) {}

        @Override
        protected void writeEntityToNBT(NBTTagCompound compound) {}
    }

    private static class OptimizedEntity extends ProbeEntity {
        OptimizedEntity() { super(null); }

        @Override
        public String getName() { return EntityNames.getName(this); }
    }

    private static final class OverrideEntity extends OptimizedEntity {
        private String name = "Subclass name";

        @Override
        public String getName() { return name; }
    }

    private static final class TranslatedEntry extends EntityEntry implements EntityNameTranslationAccess {
        private final EntityNameTranslation translation = EntityNameTranslation.create();

        private TranslatedEntry(Class<? extends Entity> type, String name) {
            super(type, name);
        }

        @Override
        public String actinium$getTranslatedName() {
            return translation.get(getName());
        }
    }
}

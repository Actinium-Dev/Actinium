package com.dhj.actinium.render.entity;

import net.minecraft.util.text.translation.I18n;

final class EntityNameTranslationImpl implements EntityNameTranslation {
    private volatile Translation translation;

    @Override
    public String get(String registeredName) {
        if (registeredName == null) registeredName = "generic";
        final long generation = EntityNames.translationGeneration();
        final Translation cached = translation;
        if (cached != null && cached.generation == generation && cached.registeredName.equals(registeredName)) {
            return cached.value;
        }
        final String value = I18n.translateToLocal(EntityNames.translationKey(registeredName));
        translation = new Translation(generation, registeredName, value);
        return value;
    }

    private record Translation(long generation, String registeredName, String value) {}
}

package com.dhj.actinium.render.entity;

/** Stores a registered type's default translation until its language or name changes. */
public interface EntityNameTranslation {
    /** Creates storage owned by one registered entity type. */
    static EntityNameTranslation create() {
        return new EntityNameTranslationImpl();
    }

    /** Resolves the current registered name without repeating unchanged language lookups. */
    String get(String registeredName);
}

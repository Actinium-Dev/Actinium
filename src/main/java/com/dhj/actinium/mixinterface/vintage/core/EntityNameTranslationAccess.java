package com.dhj.actinium.mixinterface.vintage.core;

/** Exposes the default translation stored on a registered entity type. */
public interface EntityNameTranslationAccess {
    /** Returns the current default name, refreshing it after a language reload. */
    String actinium$getTranslatedName();
}

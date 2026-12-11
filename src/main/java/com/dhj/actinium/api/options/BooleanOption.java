package com.dhj.actinium.api.options;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Stores the binding and localized labels for a boolean setting contributed by another mod. */
public final class BooleanOption {
    private final String modId;
    private final String nameKey;
    private final String tooltipKey;
    private final BooleanSupplier getter;
    private final Consumer<Boolean> setter;
    private final Runnable save;

    private BooleanOption(Builder builder) {
        this.modId = builder.modId;
        this.nameKey = builder.nameKey;
        this.tooltipKey = builder.tooltipKey;
        this.getter = builder.getter;
        this.setter = builder.setter;
        this.save = builder.save;
    }

    /** Returns the mod ID used to place this setting in that mod's video settings tab. */
    public String getModId() {
        return this.modId;
    }

    /** Returns the translation key used for this setting's label. */
    public String getNameKey() {
        return this.nameKey;
    }

    /** Returns the translation key used for this setting's tooltip. */
    public String getTooltipKey() {
        return this.tooltipKey;
    }

    /** Reads the setting's currently applied value. */
    public boolean getValue() {
        return this.getter.getAsBoolean();
    }

    /** Writes a value to the setting's backing configuration. */
    public void setValue(boolean value) {
        this.setter.accept(value);
    }

    /** Returns the callback invoked when Apply saves this mod's changed settings. */
    public Runnable getSave() {
        return this.save;
    }

    /** Builds and registers one boolean video setting. */
    public static final class Builder {
        private final String modId;
        private final String nameKey;
        private String tooltipKey;
        private BooleanSupplier getter;
        private Consumer<Boolean> setter;
        private Runnable save = () -> { };

        Builder(String modId, String nameKey) {
            this.modId = modId;
            this.nameKey = nameKey;
        }

        /** Sets the required translation key for the setting's tooltip. */
        public Builder tooltip(String tooltipKey) {
            this.tooltipKey = Objects.requireNonNull(tooltipKey, "tooltipKey");
            return this;
        }

        /** Sets the getter and setter for the backing configuration value. */
        public Builder binding(BooleanSupplier getter, Consumer<Boolean> setter) {
            this.getter = Objects.requireNonNull(getter, "getter");
            this.setter = Objects.requireNonNull(setter, "setter");
            return this;
        }

        /** Sets an optional callback for saving the backing configuration. */
        public Builder onSave(Runnable save) {
            this.save = Objects.requireNonNull(save, "save");
            return this;
        }

        /** Registers the option. Call during mod initialization so it is present when video settings are opened. */
        public BooleanOption register() {
            Objects.requireNonNull(this.getter, "binding must be set before register()");
            Objects.requireNonNull(this.setter, "binding must be set before register()");
            Objects.requireNonNull(this.tooltipKey, "tooltip must be set before register()");
            BooleanOption option = new BooleanOption(this);
            VideoSettings.register(option);
            return option;
        }
    }
}

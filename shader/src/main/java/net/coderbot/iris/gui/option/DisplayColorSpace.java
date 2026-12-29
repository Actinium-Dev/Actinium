package net.coderbot.iris.gui.option;

/** Ordinals are shared by currentColorSpace and the pack's COLOR_SPACE_* macros. */
public enum DisplayColorSpace {
    SRGB("sRGB"),
    DCI_P3("DCI-P3"),
    DISPLAY_P3("Display P3"),
    REC2020("Rec. 2020"),
    ADOBE_RGB("Adobe RGB");

    private final String displayName;

    DisplayColorSpace(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}

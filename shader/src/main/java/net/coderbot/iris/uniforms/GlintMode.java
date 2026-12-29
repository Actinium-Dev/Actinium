package net.coderbot.iris.uniforms;

/** The fourth unsigned short in the entity attribute selects the glint UV projection. */
public enum GlintMode {
    NONE,
    ITEM,
    ARMOR,
    DECAL,
    HAND_DECAL,
    ENTITY;

    private static final GlintMode[] MODES = values();

    public static GlintMode fromEntityInfo(long info) {
        return MODES[(int) (info >>> 48)];
    }
}

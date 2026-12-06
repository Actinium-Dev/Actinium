package com.gtnewhorizons.angelica.glsm.debug;

/** Receives PBR resource facts without retaining Minecraft textures or atlas objects. */
public interface PbrDiagnostics {
    /** Allows the shader bridge to skip extracting details while diagnostics are disabled. */
    boolean isEnabled();
    /** Records a loaded sprite; metadataFrames is -1 when animation metadata is absent. */
    void spriteLoaded(String type, String location, int width, int height, int frames, int metadataFrames);
    /** Records a successfully loaded standalone texture. */
    void textureLoaded(String type, String location);
    /** Records a missing optional PBR sprite and the resource loader's exception type. */
    void spriteMissing(String type, String location, String reason);
    /** Records a failed sprite load with its original exception. */
    void spriteFailed(String type, String location, Throwable failure);
    /** Records atlas dimensions and the number of uploaded and animated sprites. */
    void atlasUploaded(String type, String location, int width, int height, int mipLevel, int sprites, int animated);
    /** Records an atlas release before its resource identity becomes unavailable. */
    void atlasClosed(String type, String location);
}

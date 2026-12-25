package com.dhj.actinium.api.render.world;

/** Describes the scene content represented by a motion-vector texture. */
public enum Coverage {
    /** Motion vectors describe camera reconstruction only. */
    CAMERA,
    /** Motion vectors describe dynamic objects supplied by an external renderer. */
    DYNAMIC_OBJECTS,
    /** Motion vectors include camera reconstruction and dynamic objects. */
    CAMERA_AND_DYNAMIC_OBJECTS
}

package com.gtnewhorizons.angelica.glsm.debug.capture;

/** Distinguishes observed objects from allocation, storage replacement and deferred deletion. */
public enum CaptureResourceAction { OBSERVE, CREATE, STORAGE, DELETE_REQUEST }

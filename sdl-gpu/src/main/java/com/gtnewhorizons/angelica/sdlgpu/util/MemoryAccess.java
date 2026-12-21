package com.gtnewhorizons.angelica.sdlgpu.util;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
/** Native memory operations used by upload, readback and uniform staging. */
public final class MemoryAccess {
    private MemoryAccess() {}

    public static byte getByte(long address) { return MemoryUtilities.memGetByte(address); }
    public static void putByte(long address, byte value) { MemoryUtilities.memPutByte(address, value); }

    public static short getShort(long address) { return MemoryUtilities.memGetShort(address); }
    public static void putShort(long address, short value) { MemoryUtilities.memPutShort(address, value); }

    public static int getInt(long address) { return MemoryUtilities.memGetInt(address); }
    public static void putInt(long address, int value) { MemoryUtilities.memPutInt(address, value); }

    public static float getFloat(long address) { return MemoryUtilities.memGetFloat(address); }
    public static void putFloat(long address, float value) { MemoryUtilities.memPutFloat(address, value); }

    public static long getLong(long address) { return MemoryUtilities.memGetLong(address); }
    public static void putLong(long address, long value) { MemoryUtilities.memPutLong(address, value); }

    public static long getAddress(long address) { return MemoryUtilities.memGetAddress(address); }
    public static void putAddress(long address, long value) { MemoryUtilities.memPutAddress(address, value); }

    public static void copyFloatsToAddr(float[] source, int sourceOffset, long destination, int count) {
        for (int i = 0; i < count; i++) {
            MemoryUtilities.memPutFloat(destination + (long) i * Float.BYTES, source[sourceOffset + i]);
        }
    }
}

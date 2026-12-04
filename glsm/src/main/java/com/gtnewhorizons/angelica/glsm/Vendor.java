package com.gtnewhorizons.angelica.glsm;

public enum Vendor {
    AMD("amd"),
    INTEL("intel"),
    MESA("mesa"),
    NVIDIA("nvidia"),
    UNKNOWN("");

    /**
     * Shared declaration-order values; callers must not modify this array.
     */
    public static final Vendor[] VALUES = values();

    final String[] names;

    Vendor(String... names) {
        this.names = names;
    }

    public static Vendor getVendor(String vendorString) {
        for (var v : VALUES) {
            for (var name : v.names) {
                if (vendorString.contains(name)) return v;
            }
        }

        return UNKNOWN;
    }
}

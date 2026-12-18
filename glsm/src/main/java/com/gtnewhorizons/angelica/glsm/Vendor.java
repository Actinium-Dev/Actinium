package com.gtnewhorizons.angelica.glsm;

import java.util.regex.Pattern;

public enum Vendor {
    AMD("amd", "ati"),
    INTEL("intel"),
    MESA("mesa"),
    NVIDIA("nvidia"),
    QUALCOMM("qualcomm", "adreno"),
    ARM("arm", "mali"),
    APPLE("apple"),
    IMAGINATION("imagination", "powervr"),
    BROADCOM("broadcom"),
    UNKNOWN("");

    /**
     * Shared declaration-order values; callers must not modify this array.
     */
    public static final Vendor[] VALUES = values();

    // "ati" also occurs in "Corporation" and "Imagination".
    private static final Pattern ATI = Pattern.compile("\\bati\\b");

    final String[] names;

    Vendor(String... names) {
        this.names = names;
    }

    public static Vendor getVendor(String vendorString) {
        for (var v : VALUES) {
            for (var name : v.names) {
                if (name.equals("ati") ? ATI.matcher(vendorString).find() : vendorString.contains(name)) return v;
            }
        }

        return UNKNOWN;
    }
}

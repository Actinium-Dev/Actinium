package com.gtnewhorizons.angelica.glsm.hardware;

import com.gtnewhorizons.angelica.glsm.Vendor;

import java.util.Locale;

/**
 * Immutable snapshot of the discovered host OS, graphics backend, OpenGL identity strings,
 * mobile wrapper markers, and rendering capabilities used to match hardware presets.
 */
public final class HardwareSnapshot {
    private final String osName;
    private final String osFamily;
    private final String osArch;
    private final String backend;
    private final String glVendor;
    private final String glRenderer;
    private final String glVersion;
    private final Vendor vendor;
    private final int glMajor;
    private final int glMinor;
    private final boolean gles;
    private final boolean ltw;
    private final boolean mobileGlues;
    private final String pojavRenderer;
    private final boolean supportsMultiDrawIndirect;
    private final boolean supportsCompute;
    private final boolean supportsSsbo;
    private final boolean supportsBufferStorage;

    private HardwareSnapshot(Builder builder) {
        this.osName = nonNull(builder.osName);
        this.osFamily = normalizeOsFamily(builder.osFamily, this.osName, builder.pojavRenderer);
        this.osArch = nonNull(builder.osArch);
        this.backend = normalizeLower(builder.backend, "opengl");
        this.glVendor = nonNull(builder.glVendor);
        this.glRenderer = nonNull(builder.glRenderer);
        this.glVersion = nonNull(builder.glVersion);
        this.vendor = builder.vendor != null ? builder.vendor : Vendor.getVendor(this.glVendor.toLowerCase(Locale.ROOT));
        this.glMajor = builder.glMajor;
        this.glMinor = builder.glMinor;
        this.gles = builder.gles;
        this.ltw = builder.ltw;
        this.mobileGlues = builder.mobileGlues;
        this.pojavRenderer = nonNull(builder.pojavRenderer);
        this.supportsMultiDrawIndirect = builder.supportsMultiDrawIndirect;
        this.supportsCompute = builder.supportsCompute;
        this.supportsSsbo = builder.supportsSsbo;
        this.supportsBufferStorage = builder.supportsBufferStorage;
    }

    /** Creates a new builder for assembling a {@link HardwareSnapshot}. */
    public static Builder builder() {
        return new Builder();
    }

    /** Creates a builder initialized with all fields from this snapshot. */
    public Builder toBuilder() {
        return new Builder()
                .osName(osName)
                .osFamily(osFamily)
                .osArch(osArch)
                .backend(backend)
                .glVendor(glVendor)
                .glRenderer(glRenderer)
                .glVersion(glVersion)
                .vendor(vendor)
                .glMajor(glMajor)
                .glMinor(glMinor)
                .gles(gles)
                .ltw(ltw)
                .mobileGlues(mobileGlues)
                .pojavRenderer(pojavRenderer)
                .supportsMultiDrawIndirect(supportsMultiDrawIndirect)
                .supportsCompute(supportsCompute)
                .supportsSsbo(supportsSsbo)
                .supportsBufferStorage(supportsBufferStorage);
    }

    /** Returns the raw {@code os.name} string reported by the JVM. */
    public String osName() {
        return osName;
    }

    /** Returns the normalized OS family: {@code windows}, {@code macos}, {@code android}, {@code linux}, or {@code unknown}. */
    public String osFamily() {
        return osFamily;
    }

    /** Returns the JVM CPU architecture string (for example {@code amd64} or {@code aarch64}). */
    public String osArch() {
        return osArch;
    }

    /** Returns the active graphics backend identifier: {@code opengl}, {@code gles}, or {@code sdl_gpu}. */
    public String backend() {
        return backend;
    }

    /** Returns the raw {@code GL_VENDOR} string. */
    public String glVendor() {
        return glVendor;
    }

    /** Returns the raw {@code GL_RENDERER} string. */
    public String glRenderer() {
        return glRenderer;
    }

    /** Returns the raw {@code GL_VERSION} string. */
    public String glVersion() {
        return glVersion;
    }

    /** Returns the classified GPU vendor enum. */
    public Vendor vendor() {
        return vendor;
    }

    /** Returns the parsed OpenGL major version, or {@code 0} when unknown. */
    public int glMajor() {
        return glMajor;
    }

    /** Returns the parsed OpenGL minor version, or {@code 0} when unknown. */
    public int glMinor() {
        return glMinor;
    }

    /** Returns the packed OpenGL version ({@code major * 10 + minor}), or {@code 0} when unknown. */
    public int glVersionPacked() {
        return glMajor > 0 ? glMajor * 10 + glMinor : 0;
    }

    /** Returns whether the active context reports OpenGL ES. */
    public boolean isGles() {
        return gles;
    }

    /** Returns whether the OpenLTW mobile wrapper marker was detected. */
    public boolean isLtw() {
        return ltw;
    }

    /** Returns whether the MobileGlues translation layer was detected. */
    public boolean isMobileGlues() {
        return mobileGlues;
    }

    /** Returns the {@code POJAV_RENDERER} environment value, or empty string when absent. */
    public String pojavRenderer() {
        return pojavRenderer;
    }

    /** Returns whether indirect multi-draw is available on the active context. */
    public boolean supportsMultiDrawIndirect() {
        return supportsMultiDrawIndirect;
    }

    /** Returns whether compute shaders are available on the active context. */
    public boolean supportsCompute() {
        return supportsCompute;
    }

    /** Returns whether shader storage buffer objects are available on the active context. */
    public boolean supportsSsbo() {
        return supportsSsbo;
    }

    /** Returns whether immutable buffer storage is available on the active context. */
    public boolean supportsBufferStorage() {
        return supportsBufferStorage;
    }

    /** Returns a compact single-line summary suitable for startup diagnostics logs. */
    public String describe() {
        return "os=" + osFamily + "/" + osArch
                + ", backend=" + backend
                + ", vendor=" + vendor.name().toLowerCase(Locale.ROOT)
                + " (" + glVendor + ")"
                + ", renderer=" + glRenderer
                + ", version=" + glVersion
                + ", gles=" + gles
                + ", ltw=" + ltw
                + ", mobileGlues=" + mobileGlues
                + (pojavRenderer.isEmpty() ? "" : ", pojavRenderer=" + pojavRenderer)
                + ", caps=[mdi=" + supportsMultiDrawIndirect
                + ", compute=" + supportsCompute
                + ", ssbo=" + supportsSsbo
                + ", bufferStorage=" + supportsBufferStorage + "]";
    }

    /** Detects whether the renderer, version, or launcher environment indicates MobileGlues. */
    public static boolean detectMobileGlues(String glRenderer, String glVersion, String pojavRenderer) {
        return containsIgnoreCase(glRenderer, "mobileglues")
                || containsIgnoreCase(glVersion, "mobileglues")
                || containsIgnoreCase(pojavRenderer, "mobileglues");
    }

    /** Parses the leading {@code major.minor} pair from a {@code GL_VERSION} string into a 2-element array. */
    public static int[] parseMajorMinor(String glVersion) {
        if (glVersion == null || glVersion.isEmpty()) {
            return new int[]{0, 0};
        }
        int len = glVersion.length();
        int i = 0;
        while (i < len && !Character.isDigit(glVersion.charAt(i))) {
            i++;
        }
        int majorStart = i;
        while (i < len && Character.isDigit(glVersion.charAt(i))) {
            i++;
        }
        if (majorStart == i || i >= len || glVersion.charAt(i) != '.') {
            return new int[]{0, 0};
        }
        int major = Integer.parseInt(glVersion.substring(majorStart, i));
        i++;
        int minorStart = i;
        while (i < len && Character.isDigit(glVersion.charAt(i))) {
            i++;
        }
        if (minorStart == i) {
            return new int[]{major, 0};
        }
        int minor = Integer.parseInt(glVersion.substring(minorStart, i));
        return new int[]{major, minor};
    }

    private static String normalizeOsFamily(String explicitFamily, String osName, String pojavRenderer) {
        if (explicitFamily != null && !explicitFamily.trim().isEmpty()) {
            return explicitFamily.trim().toLowerCase(Locale.ROOT);
        }
        if (pojavRenderer != null && !pojavRenderer.trim().isEmpty()) {
            return "android";
        }
        String lower = nonNull(osName).toLowerCase(Locale.ROOT);
        if (lower.contains("win")) {
            return "windows";
        }
        if (lower.contains("mac") || lower.contains("darwin") || lower.contains("os x")) {
            return "macos";
        }
        if (lower.contains("android")) {
            return "android";
        }
        if (lower.contains("linux") || lower.contains("unix") || lower.contains("nix")) {
            return "linux";
        }
        return "unknown";
    }

    private static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static String normalizeLower(String value, String fallback) {
        if (value == null || value.trim().isEmpty()) {
            return fallback;
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static String nonNull(String value) {
        return value == null ? "" : value.trim();
    }

    /** Builder for {@link HardwareSnapshot}. */
    public static final class Builder {
        private String osName = "";
        private String osFamily = "";
        private String osArch = "";
        private String backend = "opengl";
        private String glVendor = "";
        private String glRenderer = "";
        private String glVersion = "";
        private Vendor vendor;
        private int glMajor;
        private int glMinor;
        private boolean gles;
        private boolean ltw;
        private boolean mobileGlues;
        private String pojavRenderer = "";
        private boolean supportsMultiDrawIndirect;
        private boolean supportsCompute;
        private boolean supportsSsbo;
        private boolean supportsBufferStorage;

        private Builder() {
        }

        public Builder osName(String osName) {
            this.osName = osName;
            return this;
        }

        public Builder osFamily(String osFamily) {
            this.osFamily = osFamily;
            return this;
        }

        public Builder osArch(String osArch) {
            this.osArch = osArch;
            return this;
        }

        public Builder backend(String backend) {
            this.backend = backend;
            return this;
        }

        public Builder glVendor(String glVendor) {
            this.glVendor = glVendor;
            return this;
        }

        public Builder glRenderer(String glRenderer) {
            this.glRenderer = glRenderer;
            return this;
        }

        public Builder glVersion(String glVersion) {
            this.glVersion = glVersion;
            return this;
        }

        public Builder vendor(Vendor vendor) {
            this.vendor = vendor;
            return this;
        }

        public Builder glMajor(int glMajor) {
            this.glMajor = glMajor;
            return this;
        }

        public Builder glMinor(int glMinor) {
            this.glMinor = glMinor;
            return this;
        }

        public Builder gles(boolean gles) {
            this.gles = gles;
            return this;
        }

        public Builder ltw(boolean ltw) {
            this.ltw = ltw;
            return this;
        }

        public Builder mobileGlues(boolean mobileGlues) {
            this.mobileGlues = mobileGlues;
            return this;
        }

        public Builder pojavRenderer(String pojavRenderer) {
            this.pojavRenderer = pojavRenderer;
            return this;
        }

        public Builder supportsMultiDrawIndirect(boolean supportsMultiDrawIndirect) {
            this.supportsMultiDrawIndirect = supportsMultiDrawIndirect;
            return this;
        }

        public Builder supportsCompute(boolean supportsCompute) {
            this.supportsCompute = supportsCompute;
            return this;
        }

        public Builder supportsSsbo(boolean supportsSsbo) {
            this.supportsSsbo = supportsSsbo;
            return this;
        }

        public Builder supportsBufferStorage(boolean supportsBufferStorage) {
            this.supportsBufferStorage = supportsBufferStorage;
            return this;
        }

        /** Constructs the immutable {@link HardwareSnapshot}. */
        public HardwareSnapshot build() {
            return new HardwareSnapshot(this);
        }
    }
}

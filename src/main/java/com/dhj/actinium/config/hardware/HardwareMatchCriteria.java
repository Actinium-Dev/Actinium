package com.dhj.actinium.config.hardware;

import com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Declarative matching criteria evaluated against a discovered {@link HardwareSnapshot}.
 * Null or empty criteria fields act as wildcards and always match.
 */
public final class HardwareMatchCriteria {
    private final String os;
    private final String arch;
    private final String backend;
    private final String vendor;
    private final String rendererExact;
    private final String rendererRegex;
    private final Pattern compiledRendererRegex;
    private final String versionRegex;
    private final Pattern compiledVersionRegex;
    private final String pojavRendererRegex;
    private final Pattern compiledPojavRegex;
    private final Integer minGlVersion;
    private final Integer maxGlVersion;
    private final Boolean gles;
    private final Boolean ltw;
    private final Boolean mobileGlues;
    private final Boolean supportsMultiDrawIndirect;
    private final Boolean supportsCompute;

    private HardwareMatchCriteria(Builder builder) {
        this.os = normalizeLower(builder.os);
        this.arch = normalizeLower(builder.arch);
        this.backend = normalizeLower(builder.backend);
        this.vendor = normalizeLower(builder.vendor);
        this.rendererExact = trimOrNull(builder.rendererExact);
        this.rendererRegex = trimOrNull(builder.rendererRegex);
        this.compiledRendererRegex = compileOptional(this.rendererRegex);
        this.versionRegex = trimOrNull(builder.versionRegex);
        this.compiledVersionRegex = compileOptional(this.versionRegex);
        this.pojavRendererRegex = trimOrNull(builder.pojavRendererRegex);
        this.compiledPojavRegex = compileOptional(this.pojavRendererRegex);
        this.minGlVersion = builder.minGlVersion;
        this.maxGlVersion = builder.maxGlVersion;
        this.gles = builder.gles;
        this.ltw = builder.ltw;
        this.mobileGlues = builder.mobileGlues;
        this.supportsMultiDrawIndirect = builder.supportsMultiDrawIndirect;
        this.supportsCompute = builder.supportsCompute;
    }

    /** Creates a new builder for {@link HardwareMatchCriteria}. */
    public static Builder builder() {
        return new Builder();
    }

    /** Returns a builder populated with the current criteria fields. */
    public Builder toBuilder() {
        return new Builder()
                .os(os)
                .arch(arch)
                .backend(backend)
                .vendor(vendor)
                .rendererExact(rendererExact)
                .rendererRegex(rendererRegex)
                .versionRegex(versionRegex)
                .pojavRendererRegex(pojavRendererRegex)
                .minGlVersion(minGlVersion)
                .maxGlVersion(maxGlVersion)
                .gles(gles)
                .ltw(ltw)
                .mobileGlues(mobileGlues)
                .supportsMultiDrawIndirect(supportsMultiDrawIndirect)
                .supportsCompute(supportsCompute);
    }

    /** Evaluates whether every configured predicate matches {@code snapshot}. */
    public boolean matches(HardwareSnapshot snapshot) {
        if (snapshot == null) {
            return false;
        }
        if (os != null && !os.equals(snapshot.osFamily())) {
            return false;
        }
        if (arch != null && !arch.equalsIgnoreCase(snapshot.osArch())) {
            return false;
        }
        if (backend != null && !backend.equals(snapshot.backend())) {
            return false;
        }
        if (vendor != null && !matchesVendor(snapshot, vendor)) {
            return false;
        }
        if (rendererExact != null && !rendererExact.equals(snapshot.glRenderer())) {
            return false;
        }
        if (compiledRendererRegex != null && !compiledRendererRegex.matcher(snapshot.glRenderer()).find()) {
            return false;
        }
        if (compiledVersionRegex != null && !compiledVersionRegex.matcher(snapshot.glVersion()).find()) {
            return false;
        }
        if (compiledPojavRegex != null && !compiledPojavRegex.matcher(snapshot.pojavRenderer()).find()) {
            return false;
        }
        if (minGlVersion != null && snapshot.glVersionPacked() < minGlVersion) {
            return false;
        }
        if (maxGlVersion != null && (snapshot.glVersionPacked() == 0 || snapshot.glVersionPacked() > maxGlVersion)) {
            return false;
        }
        if (gles != null && gles != snapshot.isGles()) {
            return false;
        }
        if (ltw != null && ltw != snapshot.isLtw()) {
            return false;
        }
        if (mobileGlues != null && mobileGlues != snapshot.isMobileGlues()) {
            return false;
        }
        if (supportsMultiDrawIndirect != null && supportsMultiDrawIndirect != snapshot.supportsMultiDrawIndirect()) {
            return false;
        }
        if (supportsCompute != null && supportsCompute != snapshot.supportsCompute()) {
            return false;
        }
        return true;
    }

    private static boolean matchesVendor(HardwareSnapshot snapshot, String expectedVendor) {
        String classified = snapshot.vendor().name().toLowerCase(Locale.ROOT);
        if (classified.equals(expectedVendor)) {
            return true;
        }
        return snapshot.glVendor().toLowerCase(Locale.ROOT).contains(expectedVendor);
    }

    private static Pattern compileOptional(String regex) {
        return regex == null ? null : Pattern.compile(regex);
    }

    private static String normalizeLower(String value) {
        String trimmed = trimOrNull(value);
        return trimmed == null ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    private static String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public String os() { return os; }
    public String arch() { return arch; }
    public String backend() { return backend; }
    public String vendor() { return vendor; }
    public String rendererExact() { return rendererExact; }
    public String rendererRegex() { return rendererRegex; }
    public String versionRegex() { return versionRegex; }
    public String pojavRendererRegex() { return pojavRendererRegex; }
    public Integer minGlVersion() { return minGlVersion; }
    public Integer maxGlVersion() { return maxGlVersion; }
    public Boolean gles() { return gles; }
    public Boolean ltw() { return ltw; }
    public Boolean mobileGlues() { return mobileGlues; }
    public Boolean supportsMultiDrawIndirect() { return supportsMultiDrawIndirect; }
    public Boolean supportsCompute() { return supportsCompute; }

    /** Builder for {@link HardwareMatchCriteria}. */
    public static final class Builder {
        private String os;
        private String arch;
        private String backend;
        private String vendor;
        private String rendererExact;
        private String rendererRegex;
        private String versionRegex;
        private String pojavRendererRegex;
        private Integer minGlVersion;
        private Integer maxGlVersion;
        private Boolean gles;
        private Boolean ltw;
        private Boolean mobileGlues;
        private Boolean supportsMultiDrawIndirect;
        private Boolean supportsCompute;

        private Builder() {
        }

        public Builder os(String os) { this.os = os; return this; }
        public Builder arch(String arch) { this.arch = arch; return this; }
        public Builder backend(String backend) { this.backend = backend; return this; }
        public Builder vendor(String vendor) { this.vendor = vendor; return this; }
        public Builder rendererExact(String rendererExact) { this.rendererExact = rendererExact; return this; }
        public Builder rendererRegex(String rendererRegex) { this.rendererRegex = rendererRegex; return this; }
        public Builder versionRegex(String versionRegex) { this.versionRegex = versionRegex; return this; }
        public Builder pojavRendererRegex(String pojavRendererRegex) { this.pojavRendererRegex = pojavRendererRegex; return this; }
        public Builder minGlVersion(Integer minGlVersion) { this.minGlVersion = minGlVersion; return this; }
        public Builder maxGlVersion(Integer maxGlVersion) { this.maxGlVersion = maxGlVersion; return this; }
        public Builder gles(Boolean gles) { this.gles = gles; return this; }
        public Builder ltw(Boolean ltw) { this.ltw = ltw; return this; }
        public Builder mobileGlues(Boolean mobileGlues) { this.mobileGlues = mobileGlues; return this; }
        public Builder supportsMultiDrawIndirect(Boolean supportsMultiDrawIndirect) {
            this.supportsMultiDrawIndirect = supportsMultiDrawIndirect;
            return this;
        }
        public Builder supportsCompute(Boolean supportsCompute) {
            this.supportsCompute = supportsCompute;
            return this;
        }

        /** Constructs the immutable {@link HardwareMatchCriteria}. */
        public HardwareMatchCriteria build() {
            return new HardwareMatchCriteria(this);
        }
    }
}

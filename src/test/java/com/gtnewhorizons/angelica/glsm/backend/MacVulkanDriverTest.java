package com.gtnewhorizons.angelica.glsm.backend;

import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver.Bundle;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver.Driver;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver.Install;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver.Located;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MacVulkanDriverTest {

    private static final String PREFIX = "/com/gtnewhorizons/angelica/glsm/backend/";
    private static final Bundle PRESENT = new Bundle(PREFIX, "MacVulkanDriver.class", "BackendOptions.class", "MacVulkanDriver$Driver.class");
    private static final Bundle ABSENT = new Bundle(PREFIX, "MacVulkanDriver.class", null, "absent.dylib");
    private static final Install KK_SYSTEM = new Install("/kk/libvulkan.1.dylib", "/kk/icd.json");
    private static final Install MVK_SYSTEM = new Install("/mvk/libMoltenVK.dylib", null);

    private static final Located KOSMICKRISP_JAR = new Located(Driver.KOSMICKRISP, Source.JAR, null, null);
    private static final Located MOLTENVK_JAR = new Located(Driver.MOLTENVK, Source.JAR, null, null);
    private static final Located KOSMICKRISP_SYSTEM = new Located(Driver.KOSMICKRISP, Source.SYSTEM, KK_SYSTEM.library(), KK_SYSTEM.icd());
    private static final Located MOLTENVK_SYSTEM = new Located(Driver.MOLTENVK, Source.SYSTEM, MVK_SYSTEM.library(), MVK_SYSTEM.icd());
    private static final Map<Driver, Install> INSTALLED = Map.of(Driver.KOSMICKRISP, KK_SYSTEM, Driver.MOLTENVK, MVK_SYSTEM);

    @Test
    void explicitVulkanLoaderManifestsTakePrecedenceOverTheSelectedIcd() {
        assertEquals(KK_SYSTEM.icd(), MacVulkanDriver.icdToExport(KOSMICKRISP_SYSTEM, null, ""));
        assertEquals(KK_SYSTEM.icd(), MacVulkanDriver.icdToExport(KOSMICKRISP_SYSTEM, "", null));
        assertNull(MacVulkanDriver.icdToExport(KOSMICKRISP_SYSTEM, "/custom/driver.json", null));
        assertNull(MacVulkanDriver.icdToExport(KOSMICKRISP_SYSTEM, null, "/legacy/driver.json"));
        assertNull(MacVulkanDriver.icdToExport(MOLTENVK_SYSTEM, null, null));
    }

    @Test
    void automaticSelectionPrefersKosmicKrispAndEachDriversJarOverItsSystemInstall() {
        assertEquals(List.of(KOSMICKRISP_JAR, KOSMICKRISP_SYSTEM, MOLTENVK_JAR, MOLTENVK_SYSTEM),
            MacVulkanDriver.candidates(true, null, null, true, d -> true, INSTALLED::get));
        assertEquals(List.of(KOSMICKRISP_SYSTEM, MOLTENVK_JAR, MOLTENVK_SYSTEM),
            MacVulkanDriver.candidates(true, null, null, true, d -> d == Driver.MOLTENVK, INSTALLED::get));
        assertEquals(List.of(MOLTENVK_JAR, MOLTENVK_SYSTEM),
            MacVulkanDriver.candidates(true, null, null, false, d -> true, INSTALLED::get));
        assertEquals(List.of(), MacVulkanDriver.candidates(true, null, null, true, d -> false, d -> null));
    }

    @Test
    void explicitChoiceRestrictsSearchExceptOnUnsupportedMacs() {
        assertEquals(List.of(MOLTENVK_JAR, MOLTENVK_SYSTEM),
            MacVulkanDriver.candidates(true, "", Driver.MOLTENVK, true, d -> true, INSTALLED::get));
        assertEquals(List.of(KOSMICKRISP_JAR, KOSMICKRISP_SYSTEM),
            MacVulkanDriver.candidates(true, null, Driver.KOSMICKRISP, true, d -> true, INSTALLED::get));
        assertEquals(List.of(MOLTENVK_JAR, MOLTENVK_SYSTEM),
            MacVulkanDriver.candidates(true, null, Driver.KOSMICKRISP, false, d -> true, INSTALLED::get));
        assertEquals(List.of(), MacVulkanDriver.candidates(true, null, Driver.KOSMICKRISP, true,
            d -> d == Driver.MOLTENVK, d -> null));
    }

    @Test
    void envWinsAndNonMacHasNoCandidates() {
        String path = "/env/lib.dylib";
        assertEquals(List.of(new Located(null, Source.ENV, path, null)),
            MacVulkanDriver.candidates(true, path, Driver.MOLTENVK, true, d -> true, INSTALLED::get));
        assertEquals(List.of(), MacVulkanDriver.candidates(false, path, null, true, d -> true, INSTALLED::get));
    }

    @Test
    void systemInstallNeedsEveryFile(@TempDir Path dir) throws IOException {
        final String lib = Files.createFile(dir.resolve("libvulkan.1.dylib")).toString();
        final String icd = dir.resolve("icd.json").toString();
        final String icdLib = dir.resolve("libvulkan_kosmickrisp.dylib").toString();
        assertTrue(new Install(lib, null).exists());
        assertFalse(new Install(lib, icd).exists());
        Files.createFile(dir.resolve("icd.json"));
        assertTrue(new Install(lib, icd).exists());
        assertFalse(new Install(lib, icd, icdLib).exists());
        Files.createFile(dir.resolve("libvulkan_kosmickrisp.dylib"));
        assertTrue(new Install(lib, icd, icdLib).exists());
    }

    @Test
    void jarIsExtractedOnceAndNotRewritten(@TempDir Path dir) {
        final File out = dir.resolve("natives").toFile();
        final Located first = MacVulkanDriver.resolve(KOSMICKRISP_JAR, PRESENT, out);
        final File library = new File(out, PRESENT.library());
        assertEquals(new Located(Driver.KOSMICKRISP, Source.JAR, library.getAbsolutePath(),
            new File(out, PRESENT.icd()).getAbsolutePath()), first);
        assertTrue(library.setLastModified(1_000_000L));
        final long modified = library.lastModified();
        assertEquals(first, MacVulkanDriver.resolve(KOSMICKRISP_JAR, PRESENT, out));
        assertEquals(modified, library.lastModified());
    }

    @Test
    void extractionRepairsSameLengthChangesInEveryBundleFile(@TempDir Path dir) throws IOException {
        MacVulkanDriver.resolve(KOSMICKRISP_JAR, PRESENT, dir.toFile());
        for (String name : PRESENT.files()) {
            Path file = dir.resolve(name);
            byte[] original = Files.readAllBytes(file);
            byte[] damaged = original.clone();
            damaged[0] ^= 1;
            Files.write(file, damaged);
            MacVulkanDriver.resolve(KOSMICKRISP_JAR, PRESENT, dir.toFile());
            assertArrayEquals(original, Files.readAllBytes(file), name);
        }
    }

    @Test
    void failedExtractionTriesTheNextCandidate(@TempDir Path dir) throws IOException {
        final File blocker = Files.createFile(dir.resolve("blocker")).toFile();
        assertNull(MacVulkanDriver.resolve(MOLTENVK_JAR, PRESENT, new File(blocker, "natives")));
        assertEquals(MOLTENVK_SYSTEM, MacVulkanDriver.firstResolved(List.of(KOSMICKRISP_JAR, MOLTENVK_SYSTEM),
            dir.toFile(), d -> ABSENT));
        assertEquals(MacVulkanDriver.NONE, MacVulkanDriver.firstResolved(List.of(KOSMICKRISP_JAR), dir.toFile(), d -> ABSENT));
    }

    @Test
    void envAndSystemResolveWithoutExtracting(@TempDir Path dir) {
        final File out = dir.resolve("natives").toFile();
        final Located env = new Located(null, Source.ENV, "/env/lib.dylib", null);
        assertEquals(env, MacVulkanDriver.resolve(env, null, out));
        assertEquals(KOSMICKRISP_SYSTEM, MacVulkanDriver.resolve(KOSMICKRISP_SYSTEM, null, out));
        assertFalse(out.exists());
    }

    @Test
    void archAndOsVersion() {
        assertEquals("arm64", MacVulkanDriver.archName("aarch64"));
        assertEquals("x64", MacVulkanDriver.archName("x86_64"));
        assertTrue(MacVulkanDriver.kosmicKrispSupported("arm64", "26.1"));
        assertTrue(MacVulkanDriver.kosmicKrispSupported("arm64", "26"));
        assertTrue(MacVulkanDriver.kosmicKrispSupported("arm64", "27.0"));
        assertTrue(MacVulkanDriver.kosmicKrispSupported("arm64", "16.0"));
        assertFalse(MacVulkanDriver.kosmicKrispSupported("arm64", "15.7.2"));
        assertFalse(MacVulkanDriver.kosmicKrispSupported("x64", "26.1"));
        assertFalse(MacVulkanDriver.kosmicKrispSupported("arm64", ""));
    }
}

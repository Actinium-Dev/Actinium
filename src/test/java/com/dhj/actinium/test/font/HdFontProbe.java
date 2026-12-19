package com.dhj.actinium.test.font;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.dhj.actinium.resourcepack.hd.ResourcePackHd;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.test.font.mixinterface.FontTextureBinding;
import com.gtnewhorizons.angelica.client.font.BatchingFontRenderer;
import com.gtnewhorizons.angelica.client.font.FontProvider;
import com.gtnewhorizons.angelica.client.font.FontProviderMC;
import com.gtnewhorizons.angelica.client.font.FontStrategist;
import com.gtnewhorizons.angelica.config.FontConfig;
import com.gtnewhorizons.angelica.mixins.interfaces.FontRendererAccessor;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.main.GameConfiguration;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.SimpleResource;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Session;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises transformed FontRenderer entry points and captures geometry before device submission. */
public final class HdFontProbe {
    private static final ResourceLocation FONT = new ResourceLocation("textures/font/ascii.png");
    private static final List<Float> positions = new ArrayList<>();
    private static final List<Float> textureCoordinates = new ArrayList<>();
    private static final List<ResourceLocation> bindings = new ArrayList<>();
    private static final SimpleReloadableResourceManager resources = new SimpleReloadableResourceManager(new MetadataSerializer());
    private static final SimpleReloadableResourceManager splashResources = new SimpleReloadableResourceManager(new MetadataSerializer());
    private static float u;
    private static boolean batchDrawing;

    public static void main(String[] arguments) throws Exception {
        var folder = Path.of(".").toAbsolutePath().toFile();
        var client = new Minecraft(new GameConfiguration(
                new GameConfiguration.UserInformation(new Session("FontTest", "0", "", "legacy"),
                        new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY),
                new GameConfiguration.DisplayInformation(64, 64, false, false),
                new GameConfiguration.FolderInformation(folder, folder, folder, null),
                new GameConfiguration.GameInformation(false, "1.12.2", "release"),
                new GameConfiguration.ServerInformation(null, 0))) {
            @Override public IResourceManager getResourceManager() { return resources; }
        };
        client.gameSettings = new GameSettings();
        client.renderEngine = new TextureManager(resources) {
            @Override public void bindTexture(ResourceLocation location) { bindings.add(location); }
        };
        ActiniumRuntime.options().resourcePacks.extendedTextures = true;
        FontConfig.glyphScale = 1;
        FontConfig.glyphAspect = 0;
        FontConfig.glyphSpacing = 0;
        FontConfig.whitespaceScale = 1;
        FontConfig.boldCopies = 1;
        ResourcePackHd.register();
        Path base = Path.of("base/assets/minecraft");
        Files.createDirectories(base.resolve("textures/font"));
        ImageIO.write(new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB), "png", base.resolve("textures/font/ascii.png").toFile());
        byte[] unicode = new byte[65536];
        unicode['Ж'] = 0x08;
        unicode['A'] = 0x06;
        Files.createDirectories(base.resolve("font"));
        Files.write(base.resolve("font/glyph_sizes.bin"), unicode);
        Path hd = Path.of("hd/assets/minecraft/mcpatcher/font");
        Files.createDirectories(hd);
        ImageIO.write(new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB), "png", hd.resolve("ascii.png").toFile());
        ImageIO.write(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB), "png", hd.resolve("unicode_page_04.png").toFile());
        Files.writeString(hd.resolve("ascii.properties"), "width.65=2.75\nwidth.66=12.75\nwidth.90=0\noffsetBold=0.25\nblend=off\n");
        List<IResourcePack> packs = List.of(new FolderResourcePack(Path.of("base").toFile()), new FolderResourcePack(Path.of("hd").toFile()));
        Path splashFont = Path.of("splash/assets/minecraft/font");
        Files.createDirectories(splashFont);
        byte[] splashWidths = unicode.clone();
        splashWidths['Ж'] = 0x04;
        Files.write(splashFont.resolve("glyph_sizes.bin"), splashWidths);
        splashResources.reloadResources(List.of(packs.getFirst(), new FolderResourcePack(Path.of("splash").toFile())));
        var splash = new SplashProbeFont(client);
        assertEquals(3.5F, unicodeProvider(splash).getXAdvance('Ж'));
        resources.reloadResources(packs);
        verifyPlaceholderGlyphStream(client);
        var font = new ProbeFont(client);
        reload(packs, font);
        if (Boolean.getBoolean("fontTest.emojicord")) {
            draw(font, "AAAA");
            assertEquals(12, font.position());
            assertEquals(font.position(), font.getStringWidth("AAAA"));
            assertEquals("AAA", font.trimStringToWidth("AAAA", 11));
            draw(font, "§lAAAA");
            assertEquals(font.position(), font.getStringWidth("§lAAAA"));
            Files.writeString(Path.of("hd-font.ok"), "passed");
            return;
        }
        assertEquals(3, font.getCharWidth('A'));
        assertEquals(11, font.getStringWidth("AAAA"));
        assertEquals(12, font.getStringWidth("§lAAAA"));
        assertEquals(17, font.getStringWidth("§lAA§cAAAA"));
        assertEquals("AA", font.trimStringToWidth("AAAA", 8));
        assertEquals("AA", font.trimStringToWidth("AAAA", 8, true));
        assertEquals("§lAA", font.trimStringToWidth("§lAAAA", 8));
        assertEquals(List.of("AA", "AA"), font.listFormattedStringToWidth("AAAA", 6));
        assertEquals(List.of("AAAA"), font.listFormattedStringToWidth("AAAA", 11));
        assertEquals(List.of("§lAAAA", "§lA"), font.listFormattedStringToWidth("§lAAAAA", 12));

        splash.onResourceManagerReload(splashResources);
        assertNotSame(unicodeProvider(font), unicodeProvider(splash));
        assertEquals(5.5F, unicodeProvider(font).getXAdvance('Ж'));
        assertEquals(3.5F, unicodeProvider(splash).getXAdvance('Ж'));
        assertEquals(new ResourceLocation("textures/font/unicode_page_04.png"), unicodeProvider(splash).getTexture('Ж'));
        assertEquals(6, splash.getCharWidth('A'));
        assertEquals(12, splash.getStringWidth("AA"));
        draw(splash, "AA");
        assertEquals(12, splash.position());
        assertEquals(3, font.getCharWidth('A'));
        draw(splash, "A A");
        assertEquals(16, splash.position());
        draw(splash, "§lAA");
        assertEquals(14, splash.position());
        verifySplashTextureBinding(splash, font);
        verifySgaProviderSelection(font, client.renderEngine);

        draw(font, "AAAA");
        assertEquals(!Boolean.getBoolean("actinium.disableFontBatcher"), batchDrawing);
        assertEquals(11, font.position());
        assertEquals(0, positions.get(0));
        assertEquals(2.75F, positions.get(4));
        assertEquals(5.5F, positions.get(8));
        draw(font, "§lAA");
        assertEquals(6, font.position());
        assertEquals(0.25F, positions.get(4));
        assertEquals(3F, positions.get(8));
        draw(font, "BA");
        assertEquals(15.5F, font.position());
        assertEquals(6.99F, positions.get(2) - positions.get(0), 0.00001F);
        assertEquals(6.99F / 128, textureCoordinates.get(2) - textureCoordinates.get(0), 0.00001F);
        assertEquals(12.75F, positions.get(4));
        draw(font, "§lAЖЖA");
        assertEquals(18, font.position());
        assertEquals(18, font.getStringWidth("§lAЖЖA"));
        assertEquals(new ResourceLocation("mcpatcher/font/unicode_page_04.png"), unicodeProvider(font).getTexture('Ж'));
        assertEquals(5.5F, unicodeProvider(font).getXAdvance('Ж'));

        for (String text : List.of("A A", "A\u00a0A", "§lA A", "§lA\u00a0A", "ZA", "§lZA")) {
            draw(font, text);
            assertEquals(Math.round(font.position()), font.getStringWidth(text), text);
        }
        if (!Boolean.getBoolean("actinium.disableFontBatcher")) {
            FontConfig.glyphSpacing = 0.75F;
            draw(font, "ZAA");
            assertEquals(7.75F, font.position());
            assertEquals(8, font.getStringWidth("ZAA"));
            assertEquals(List.of("ZA", "A"), font.listFormattedStringToWidth("ZAA", 7));
            FontConfig.glyphSpacing = 0;
        }
        font.setUnicodeFlag(true);
        draw(font, "§lA A\u00a0A");
        assertEquals(24, font.position());
        assertEquals(24, font.getStringWidth("§lA A\u00a0A"));
        font.setUnicodeFlag(false);

        unicode['Ж'] = 0x0a;
        Files.write(base.resolve("font/glyph_sizes.bin"), unicode);
        reload(packs, font);
        assertEquals(6.5F, unicodeProvider(font).getXAdvance('Ж'));
        assertEquals(3.5F, unicodeProvider(splash).getXAdvance('Ж'));
        Files.writeString(hd.resolve("ascii.properties"), "width.65=0\nblend=off\n");
        reload(packs, font);
        int reloads = font.reloads;
        draw(font, "AA");
        assertEquals(0, font.position());
        assertEquals(0, font.getStringWidth("AA"));
        assertEquals(0, font.getCharWidth('A'));
        assertEquals(reloads, font.reloads);
        ActiniumRuntime.options().resourcePacks.extendedTextures = false;
        reload(packs, font);
        assertFalse(ResourcePackHd.hasFont(FONT));
        ActiniumRuntime.options().resourcePacks.extendedTextures = true;
        reload(List.of(packs.getFirst()), font);
        assertFalse(ResourcePackHd.hasFont(FONT));
        assertEquals(new ResourceLocation("textures/font/unicode_page_04.png"), unicodeProvider(font).getTexture('Ж'));
        assertEquals(1, font.getCharWidth('A'));
        assertTrue(bindings.contains(new ResourceLocation("mcpatcher/font/ascii.png")) || !Boolean.getBoolean("actinium.disableFontBatcher"));
        Files.writeString(Path.of("hd-font.ok"), "passed");
    }

    private static FontProvider unicodeProvider(FontRenderer font) {
        return FontStrategist.getFontProvider(((FontRendererAccessor) font).angelica$getBatcher(), 'Ж', false, true);
    }

    /** Xaero's waypoint editor supplies a font resource whose bulk reads always return zero. */
    private static void verifyPlaceholderGlyphStream(Minecraft client) {
        var glyphs = new InputStream() {
            boolean requested;

            @Override public int read() {
                throw new AssertionError("Unexpected single-byte read of placeholder glyphs");
            }

            @Override public int read(byte[] bytes, int offset, int length) {
                if (requested) throw new AssertionError("Retried a zero-byte glyph read");
                requested = true;
                return 0;
            }
        };
        new FontRenderer(client.gameSettings, FONT, client.renderEngine, false) {
            @Override protected IResource getResource(ResourceLocation location) {
                return new SimpleResource("placeholder", location, glyphs, null, new MetadataSerializer());
            }
        };
        assertTrue(glyphs.requested);
    }

    private static void verifySgaProviderSelection(FontRenderer font, TextureManager textures) {
        var texture = new ResourceLocation("textures/font/ascii_sga.png");
        int[] widths = new int[256];
        widths[FontProviderMC.lookupMcFontPosition('A')] = 7;
        byte[] unicodeWidths = new byte[65536];
        unicodeWidths['Ж'] = 0x04;
        var renderer = new BatchingFontRenderer(font, widths, unicodeWidths, new int[32], texture, textures);
        FontProvider primary = FontStrategist.getFontProvider(renderer, 'A', false, false);
        FontProvider unicode = FontStrategist.getFontProvider(renderer, 'Ж', false, false);
        assertNotSame(primary, unicode);
        assertNotSame(unicodeProvider(font), unicode);
        for (boolean bookMode : new boolean[] {false, true}) {
            renderer.setBookMode(bookMode);
            for (boolean forceUnicode : new boolean[] {false, true}) {
                FontProvider selected = FontStrategist.getFontProvider(renderer, 'A', false, forceUnicode);
                assertSame(primary, selected);
                assertSame(texture, selected.getTexture('A'));
                assertEquals(7F, selected.getXAdvance('A'));
                assertSame(unicode, FontStrategist.getFontProvider(renderer, 'Ж', false, forceUnicode));
                assertEquals(3.5F, unicode.getXAdvance('Ж'));
            }
        }
        assertEquals(2.75F, FontStrategist.getFontProvider(
                ((FontRendererAccessor) font).angelica$getBatcher(), 'A', false, false).getXAdvance('A'));
        assertEquals(5.5F, unicodeProvider(font).getXAdvance('Ж'));
    }

    private static void reload(List<IResourcePack> packs, FontRenderer font) {
        var listenerIndex = new ResourcePackIndex[1];
        ResourcePackReload.reload(resources, packs, () -> {
            resources.reloadResources(packs);
            ResourcePackReload.beforeListeners(resources);
            listenerIndex[0] = ResourcePackReload.indexFor(resources);
            font.onResourceManagerReload(resources);
        });
        assertSame(listenerIndex[0], ResourcePackReload.indexFor(resources));
    }

    private static void draw(FontRenderer font, String text) {
        positions.clear();
        textureCoordinates.clear();
        batchDrawing = false;
        bindings.clear();
        font.drawString(text, 0, 0, -1, false);
        if (font instanceof SplashProbeFont) {
            assertFalse(bindings.isEmpty());
            bindings.forEach(texture -> assertSame(SplashProbeFont.TEXTURE, texture));
        }
    }

    private static void verifySplashTextureBinding(FontRenderer splash, FontRenderer clientFont) {
        FontTextureBinding binder = (FontTextureBinding) ((FontRendererAccessor) splash).angelica$getBatcher();
        clientFont.getCharWidth('A');
        bindings.clear();
        int textureId = binder.actinium$bindFontTexture(SplashProbeFont.TEXTURE);
        assertSame(SplashProbeFont.TEXTURE, bindings.getLast());
        assertEquals(System.identityHashCode(SplashProbeFont.TEXTURE), textureId);

        ResourceLocation equalPath = new ResourceLocation(SplashProbeFont.TEXTURE.toString());
        assertEquals(SplashProbeFont.TEXTURE, equalPath);
        assertThrows(IllegalArgumentException.class, () -> binder.actinium$bindFontTexture(equalPath));
        ResourceLocation unicodePage = new ResourceLocation("textures/font/unicode_page_04.png");
        assertThrows(IllegalArgumentException.class, () -> binder.actinium$bindFontTexture(unicodePage));
        assertSame(SplashProbeFont.TEXTURE, bindings.getLast());
    }

    /** Models the driver query after the owning renderer has accepted its texture. */
    public static int boundTexture(int name) {
        if (name != GL11.GL_TEXTURE_BINDING_2D) throw new AssertionError("Unexpected driver query: " + name);
        return System.identityHashCode(bindings.getLast());
    }

    public static void texture(float nextU, float nextV) { u = nextU; }

    public static void batchTexture(ResourceLocation texture) { bindings.add(texture); }

    public static void vertex(float x, float y) {
        positions.add(x);
        textureCoordinates.add(u);
    }

    public static void batchGlyph(float x, float y, float width, float startU, float uSize) {
        batchDrawing = true;
        positions.addAll(List.of(x, x, x + width, x + width));
        textureCoordinates.addAll(List.of(startU, startU, startU + uSize, startU + uSize));
    }

    private static final class SplashProbeFont extends FontRenderer {
        private static final ResourceLocation TEXTURE = new ResourceLocation("textures/font/ascii.png");

        SplashProbeFont(Minecraft client) {
            super(client.gameSettings, TEXTURE, null, false);
            charWidth[FontProviderMC.lookupMcFontPosition('A')] = 6;
        }

        float position() { return posX; }

        @Override
        public void onResourceManagerReload(IResourceManager manager) {
            super.onResourceManagerReload(manager);
            charWidth[FontProviderMC.lookupMcFontPosition('A')] = 6;
        }

        @Override
        protected IResource getResource(ResourceLocation location) throws IOException {
            return splashResources.getResource(location);
        }

        @Override
        protected void bindTexture(ResourceLocation location) {
            if (location != TEXTURE) throw new IllegalArgumentException("Splash font accepts only its own texture object");
            bindings.add(location);
        }
    }

    private static final class ProbeFont extends FontRenderer {
        private int reloads;

        ProbeFont(Minecraft client) {
            super(client.gameSettings, FONT, client.renderEngine, false);
        }

        float position() { return posX; }

        @Override
        public void onResourceManagerReload(IResourceManager manager) {
            reloads++;
            super.onResourceManagerReload(manager);
        }

        @Override
        protected IResource getResource(ResourceLocation location) throws IOException {
            IResource resource = super.getResource(location);
            if (!location.getPath().equals("font/glyph_sizes.bin")) return resource;
            var stream = new FilterInputStream(resource.getInputStream()) {
                @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                    return super.read(bytes, offset, Math.min(length, 13));
                }

                @Override public void close() throws IOException { resource.close(); }
            };
            return new SimpleResource(resource.getResourcePackName(), location, stream, null, new MetadataSerializer());
        }
    }
}

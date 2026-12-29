package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.client.rendering.TextureTracker;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import com.mojang.authlib.properties.PropertyMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelFormat;
import net.coderbot.iris.gl.texture.PixelType;
import net.coderbot.iris.gl.texture.TextureAccess;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.PackDirectivesTestFixture;
import net.coderbot.iris.shaderpack.texture.CustomTextureData;
import net.coderbot.iris.shaderpack.texture.TextureFilteringData;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.texture.pbr.PBRTextureManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfiguration;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.AbstractResourcePack;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class CustomTextureManagerGLTest extends GLStateManagerIntegrationFixture {
    private static final String NAMESPACE = "actiniumtest";
    private static final int[] TEXTURE_A_COLOR = {20, 180, 60, 255};
    private static final int[] TEXTURE_B_COLOR = {180, 40, 200, 255};

    @TempDir
    Path directory;

    private TextureManager textureManager;

    @BeforeEach
    void setUp() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("CustomTextureManagerGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        while (GL11.glGetError() != GL11.GL_NO_ERROR) { }

        SimpleReloadableResourceManager resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        Map<String, byte[]> files = new HashMap<>();
        files.put("assets/" + NAMESPACE + "/textures/custom/lazy.png", encodePng(TEXTURE_A_COLOR));
        files.put("assets/" + NAMESPACE + "/textures/custom/already.png", encodePng(TEXTURE_B_COLOR));
        for (String extension : new String[]{"", ".png"}) {
            files.put("assets/" + NAMESPACE + "/textures/example" + extension, encodePng(TEXTURE_A_COLOR));
            files.put("assets/" + NAMESPACE + "/textures/example_n" + extension, encodePng(TEXTURE_B_COLOR));
            files.put("assets/" + NAMESPACE + "/textures/example_s" + extension, encodePng(TEXTURE_A_COLOR));
        }
        files.put("assets/" + NAMESPACE + "/textures/side_n", encodePng(TEXTURE_A_COLOR));
        files.put("assets/" + NAMESPACE + "/textures/side_e", encodePng(TEXTURE_B_COLOR));
        resources.reloadResourcePack(new MemoryResourcePack(files));
        textureManager = new TextureManager(resources);

        File folder = directory.toFile();
        final TextureManager textures = textureManager;
        final IResourceManager resourceManager = resources;
        Minecraft client = new Minecraft(new GameConfiguration(
            new GameConfiguration.UserInformation(new Session("TextureTest", "0", "", "legacy"),
                new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY),
            new GameConfiguration.DisplayInformation(WINDOW_WIDTH, WINDOW_HEIGHT, false, false),
            new GameConfiguration.FolderInformation(folder, folder, folder, null),
            new GameConfiguration.GameInformation(false, "1.12.2", "release"),
            new GameConfiguration.ServerInformation(null, 0))) {
            @Override
            public TextureManager getTextureManager() {
                return textures;
            }

            @Override
            public IResourceManager getResourceManager() {
                return resourceManager;
            }
        };
        client.gameSettings = new GameSettings();
    }

    @AfterEach
    void tearDown() {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        while (GL11.glGetError() != GL11.GL_NO_ERROR) { }
    }

    @Test
    void unregisteredResourceDataIsLoadedIntoTextureManager() {
        ResourceLocation location = new ResourceLocation(NAMESPACE, "textures/custom/lazy.png");
        assertNull(textureManager.getTexture(location));

        EnumMap<TextureStage, Object2ObjectMap<String, CustomTextureData>> stageMap = new EnumMap<>(TextureStage.class);
        Object2ObjectMap<String, CustomTextureData> compositeMap = new Object2ObjectOpenHashMap<>();
        compositeMap.put("sky", new CustomTextureData.ResourceData(location.getNamespace(), location.getPath()));
        stageMap.put(TextureStage.COMPOSITE_AND_FINAL, compositeMap);

        Object2ObjectMap<String, CustomTextureData> irisMap = new Object2ObjectOpenHashMap<>();
        irisMap.put("skySampler", new CustomTextureData.ResourceData(location.getNamespace(), location.getPath()));

        CustomTextureManager manager = new CustomTextureManager(
            PackDirectivesTestFixture.createDefault(), stageMap, irisMap, Optional.empty());
        try {
            ITextureObject registered = textureManager.getTexture(location);
            assertNotNull(registered, "ResourceData texture must be registered in TextureManager");

            TextureAccess stageAccess = manager.getCustomTextureIdMap(TextureStage.COMPOSITE_AND_FINAL).get("sky");
            TextureAccess irisAccess = manager.getIrisCustomTextures().get("skySampler");
            assertNotNull(stageAccess);
            assertNotNull(irisAccess);

            int expectedId = registered.getGlTextureId();
            assertEquals(expectedId, stageAccess.getTextureId().getAsInt());
            assertEquals(expectedId, irisAccess.getTextureId().getAsInt());
            assertTextureColor(expectedId, 4, 4, TEXTURE_A_COLOR);
        } finally {
            manager.destroy();
            textureManager.deleteTexture(location);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void alreadyRegisteredResourceTextureIsNotReloaded() {
        ResourceLocation location = new ResourceLocation(NAMESPACE, "textures/custom/already.png");
        SimpleTexture existing = new SimpleTexture(location);
        assertTrue(textureManager.loadTexture(location, existing));

        CustomTextureManager manager = new CustomTextureManager(
            PackDirectivesTestFixture.createDefault(), new EnumMap<>(TextureStage.class),
            singleSamplerMap("existing", location), Optional.empty());
        try {
            assertSame(existing, textureManager.getTexture(location));
            TextureAccess access = manager.getIrisCustomTextures().get("existing");
            assertNotNull(access);
            assertEquals(existing.getGlTextureId(), access.getTextureId().getAsInt());
            assertTextureColor(existing.getGlTextureId(), 4, 4, TEXTURE_B_COLOR);
        } finally {
            manager.destroy();
            textureManager.deleteTexture(location);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @ParameterizedTest
    @CsvSource({"_n,''", "_s,''", "_n,.png", "_s,.png"})
    void noiseLoadsTheRequestedPbrMapWithOrWithoutAnExtension(String suffix, String extension) {
        var base = new ResourceLocation(NAMESPACE, "textures/example" + extension);
        var noise = new CustomTextureData.ResourceData(NAMESPACE, "textures/example" + suffix + extension);
        var manager = new CustomTextureManager(PackDirectivesTestFixture.createDefault(), new EnumMap<>(TextureStage.class),
            new Object2ObjectOpenHashMap<>(), Optional.of(noise));
        try {
            var texture = assertInstanceOf(SimpleTexture.class, textureManager.getTexture(base));
            int id = texture.getGlTextureId();
            TextureTracker.INSTANCE.trackTexture(id, texture);
            try {
                int sampled = manager.getNoiseTexture().getTextureId().getAsInt();
                assertNotEquals(id, sampled);
                assertTextureColor(sampled, 4, 4, suffix.equals("_n") ? TEXTURE_B_COLOR : TEXTURE_A_COLOR);
            } finally {
                PBRTextureManager.INSTANCE.onDeleteTexture(id);
                TextureTracker.INSTANCE.onDeleteTexture(id);
            }
        } finally {
            manager.destroy();
            textureManager.deleteTexture(base);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void extensionlessDirectionalNoiseUsesTheOriginalResource() {
        var north = new ResourceLocation(NAMESPACE, "textures/side_n");
        var noise = new CustomTextureData.ResourceData(NAMESPACE, north.getPath());
        var manager = new CustomTextureManager(PackDirectivesTestFixture.createDefault(), new EnumMap<>(TextureStage.class),
            new Object2ObjectOpenHashMap<>(), Optional.of(noise));
        try {
            int sampled = manager.getNoiseTexture().getTextureId().getAsInt();
            assertEquals(textureManager.getTexture(north).getGlTextureId(), sampled);
            assertTextureColor(sampled, 4, 4, TEXTURE_A_COLOR);
        } finally {
            manager.destroy();
            textureManager.deleteTexture(north);
        }
    }

    @Test
    void invalidNoiseSizeReleasesEarlierPngAndRawTexturesButKeepsManagedResources() {
        var external = new ResourceLocation(NAMESPACE, "textures/custom/already.png");
        var managed = new SimpleTexture(external);
        assertTrue(textureManager.loadTexture(external, managed));
        var stage = singleSamplerMap("atlas", external);
        var filters = new TextureFilteringData(false, false);
        stage.put("raw", new CustomTextureData.RawData2D(new byte[4], filters, InternalTextureFormat.RGBA8,
            PixelFormat.RGBA, PixelType.UNSIGNED_BYTE, 1, 1));
        var stages = new EnumMap<TextureStage, Object2ObjectMap<String, CustomTextureData>>(TextureStage.class);
        stages.put(TextureStage.COMPOSITE_AND_FINAL, stage);
        var custom = new Object2ObjectOpenHashMap<String, CustomTextureData>();
        custom.put("image", new CustomTextureData.PngData(filters, encodePng(TEXTURE_B_COLOR)));

        var raw = new IntArrayList();
        var png = new IntArrayList();
        var options = mock(PackDirectives.class);
        when(options.getNoiseTextureResolution()).thenAnswer(call -> {
            png.add(GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            return 0;
        });
        try {
            try (var capture = mockStatic(CaptureResources.class)) {
                capture.when(() -> CaptureResources.created(anyString(), anyInt())).thenAnswer(call -> {
                    int id = call.getArgument(1);
                    if ("texture".equals(call.getArgument(0))) raw.add(id);
                    return id;
                });
                var failure = assertThrows(IllegalArgumentException.class,
                    () -> new CustomTextureManager(options, stages, custom, Optional.empty()));
                assertEquals(0, failure.getSuppressed().length);
            }
            int next = GLSMTextures.glGenTextures();
            try {
                System.out.printf("[IrisTextureCleanup] png=%s raw=%s managed=%d%n", png, raw, managed.getGlTextureId());
                assertFalse(raw.isEmpty());
                assertTrue(png.getInt(0) > 0);
                assertFalse(GL11.glIsTexture(png.getInt(0)), "Leaked PNG");
                for (int id : raw) assertFalse(GL11.glIsTexture(id), "Leaked raw texture " + id);
                assertTextureColor(managed.getGlTextureId(), 4, 4, TEXTURE_B_COLOR);
            } finally {
                GLSMTextures.glDeleteTextures(next);
            }
        } finally {
            textureManager.deleteTexture(external);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private static Object2ObjectMap<String, CustomTextureData> singleSamplerMap(String name, ResourceLocation location) {
        Object2ObjectMap<String, CustomTextureData> map = new Object2ObjectOpenHashMap<>();
        map.put(name, new CustomTextureData.ResourceData(location.getNamespace(), location.getPath()));
        return map;
    }

    private static void assertTextureColor(int textureId, int width, int height, int[] rgba) {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
        ByteBuffer pixels = BufferUtils.createByteBuffer(width * height * 4);
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        for (int i = 0; i < width * height; i++) {
            for (int channel = 0; channel < 4; channel++) {
                assertEquals(rgba[channel], pixels.get(i * 4 + channel) & 0xFF, "pixel " + i + " channel " + channel);
            }
        }
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
    }

    private static byte[] encodePng(int[] rgba) {
        BufferedImage image = new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB);
        int argb = (rgba[3] << 24) | (rgba[0] << 16) | (rgba[1] << 8) | rgba[2];
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                image.setRGB(x, y, argb);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static final class MemoryResourcePack extends AbstractResourcePack {
        private final Map<String, byte[]> files;

        MemoryResourcePack(Map<String, byte[]> files) {
            super((File) null);
            this.files = files;
        }

        @Override
        protected InputStream getInputStreamByName(String name) throws IOException {
            byte[] data = files.get(name);
            if (data == null) throw new FileNotFoundException(name);
            return new ByteArrayInputStream(data);
        }

        @Override
        protected boolean hasResourceName(String name) {
            return files.containsKey(name);
        }

        @Override
        public Set<String> getResourceDomains() {
            return Set.of(NAMESPACE);
        }

        @Override
        public String getPackName() {
            return "CustomTextureManagerGLTest";
        }
    }
}

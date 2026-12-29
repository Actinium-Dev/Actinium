package net.coderbot.iris.texture.pbr;

import com.gtnewhorizons.angelica.client.rendering.TextureTracker;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.mojang.authlib.properties.PropertyMap;
import net.coderbot.iris.gl.sampler.SamplerBinding;
import net.coderbot.iris.gl.state.StateUpdateNotifiers;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.samplers.PbrSamplers;
import net.coderbot.iris.texture.format.LabPBRTextureFormat;
import net.coderbot.iris.texture.pbr.loader.PBRTextureLoaderRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfiguration;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.net.Proxy;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class PBRTextureManagerGLTest extends GLStateManagerIntegrationFixture {
    private final PBRTextureManager manager = PBRTextureManager.INSTANCE;
    private final List<TestTexture> textures = new ArrayList<>();

    @BeforeAll
    static void initializeClient(@TempDir Path root) {
        var folder = root.toFile();
        var client = new Minecraft(new GameConfiguration(
                new GameConfiguration.UserInformation(new Session("PbrTest", "0", "", "legacy"),
                        new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY),
                new GameConfiguration.DisplayInformation(64, 64, false, false),
                new GameConfiguration.FolderInformation(folder, folder, folder, null),
                new GameConfiguration.GameInformation(false, "1.12.2", "release"),
                new GameConfiguration.ServerInformation(null, 0)));
        client.gameSettings = new GameSettings();
    }

    @BeforeEach
    void prepareTextures() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("PBRTextureManagerGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        manager.clear();
    }

    @AfterEach
    void releaseTextures() {
        manager.clear();
        for (TestTexture texture : textures) {
            TextureTracker.INSTANCE.onDeleteTexture(texture.getGlTextureId());
            GLSMTextures.glDeleteTextures(texture.getGlTextureId());
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void nestedLoadsKeepEachTexturesNormalAndSpecularMaps() {
        TestTexture base = texture();
        TestTexture nested = texture();
        TestTexture normal = texture();
        TestTexture specular = texture();
        TestTexture nestedNormal = texture();
        TestTexture nestedSpecular = texture();
        PBRTextureLoaderRegistry.INSTANCE.register(TestTexture.class, (texture, resources, consumer) -> {
            if (texture == base) {
                consumer.acceptNormalTexture(normal);
                manager.getOrLoadHolder(nested.getGlTextureId());
                consumer.acceptSpecularTexture(specular);
            } else if (texture == nested) {
                consumer.acceptNormalTexture(nestedNormal);
                consumer.acceptSpecularTexture(nestedSpecular);
            }
        });

        PBRTextureHolder holder = manager.getOrLoadHolder(base.getGlTextureId());
        assertSame(normal, holder.getNormalTexture());
        assertSame(specular, holder.getSpecularTexture());
        assertSame(nestedNormal, manager.getHolder(nested.getGlTextureId()).getNormalTexture());
        assertSame(nestedSpecular, manager.getHolder(nested.getGlTextureId()).getSpecularTexture());
    }

    @Test
    void recursiveLookupUsesTheDefaultUntilTheOuterLoadFinishes() {
        TestTexture base = texture();
        TestTexture normal = texture();
        PBRTextureHolder defaults = manager.getHolder(base.getGlTextureId());
        AtomicInteger loads = new AtomicInteger();
        PBRTextureLoaderRegistry.INSTANCE.register(TestTexture.class, (texture, resources, consumer) -> {
            if (loads.incrementAndGet() == 1) {
                assertSame(defaults, manager.getOrLoadHolder(base.getGlTextureId()));
            }
            consumer.acceptNormalTexture(normal);
        });

        PBRTextureHolder holder = manager.getOrLoadHolder(base.getGlTextureId());
        assertEquals(1, loads.get());
        assertSame(normal, holder.getNormalTexture());
        assertSame(holder, manager.getOrLoadHolder(base.getGlTextureId()));
    }

    @Test
    void clearRemovesCachedHoldersBeforeDeletionCallbacksRun() {
        TestTexture base = texture();
        TestTexture normal = texture();
        PBRTextureHolder defaults = manager.getHolder(base.getGlTextureId());
        PBRTextureLoaderRegistry.INSTANCE.register(TestTexture.class, (texture, resources, consumer) ->
                consumer.acceptNormalTexture(normal));
        manager.getOrLoadHolder(base.getGlTextureId());
        normal.onDelete = () -> assertSame(defaults, manager.getHolder(base.getGlTextureId()));

        manager.clear();

        assertEquals(1, normal.deletions);
        assertSame(defaults, manager.getHolder(base.getGlTextureId()));
    }

    @Test
    void bindBasedSamplerNotificationKeepsEntityUploadsOnTheDiffuseTexture() {
        int diffuse = texture().getGlTextureId();
        int specular = texture().getGlTextureId();
        ByteBuffer specularPixel = BufferUtils.createByteBuffer(4).putInt(0, 0xFF121212);
        ByteBuffer diffusePixel = BufferUtils.createByteBuffer(4).putInt(0, 0xFF8765AB);

        // The fixture uses the bind-based backend until RenderSystem.initRenderer() selects a DSA implementation.
        RenderSystem.bindTextureToUnit(GL11.GL_TEXTURE_2D, 3, specular);
        assertEquals(GL13.GL_TEXTURE3, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, specularPixel);

        var binding = new SamplerBinding(TextureType.TEXTURE_2D, 3, () -> specular, null,
                StateUpdateNotifiers.specularTextureChangeNotifier);
        try {
            binding.update();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, diffuse);
            PBRTextureManager.notifyPBRTexturesChanged();
            assertEquals(0, GLSMTextures.getActiveTextureUnit());
            assertEquals(GL13.GL_TEXTURE0, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(diffuse, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);

            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, diffuse);
            PBRTextureManager.notifyPBRTexturesChanged();
            GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 1, 1,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, diffusePixel);

            ByteBuffer actual = BufferUtils.createByteBuffer(4);
            assertEquals(diffuse, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, actual);
            assertEquals(diffusePixel.getInt(0), actual.getInt(0));
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
            assertEquals(specular, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, actual);
            assertEquals(specularPixel.getInt(0), actual.getInt(0));
        } finally {
            binding.removeListener();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        }
    }

    @Test
    void bindBasedPbrFilteringPreservesTheAlbedoAndTheNormalMap() {
        var base = texture();
        var normal = texture();
        var specular = texture();
        var format = new LabPBRTextureFormat("lab-pbr", "1.3");
        PBRTextureLoaderRegistry.INSTANCE.register(TestTexture.class, (texture, resources, consumer) -> {
            consumer.acceptNormalTexture(normal);
            consumer.acceptSpecularTexture(specular);
        });
        for (TestTexture map : new TestTexture[]{normal, specular}) {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, map.getGlTextureId());
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        }
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, base.getGlTextureId());
        var filters = new PbrSamplers();
        try {
            filters.beginFrame(1);
            filters.bind(manager.getOrLoadHolder(base.getGlTextureId()), format);
            assertEquals(0, filters.sampler(PBRType.SPECULAR));
            assertEquals(base.getGlTextureId(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, filters.texture(PBRType.NORMAL));
            assertEquals(GL11.GL_LINEAR_MIPMAP_LINEAR, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER));
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, filters.texture(PBRType.SPECULAR));
            assertEquals(GL11.GL_NEAREST_MIPMAP_NEAREST, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER));
            assertEquals(GL11.GL_NEAREST, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER));
        } finally {
            filters.destroy();
        }
    }

    @Test
    void labPbrSpecularRetainsMipmapsOnlyWhenTheOriginalFilterUsesThem() {
        final TestTexture specular = texture();
        final int id = specular.getGlTextureId();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, id);
        final var format = new LabPBRTextureFormat("lab-pbr", "1.3");

        RenderSystem.texParameteri(id, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
        format.setupTextureParameters(PBRType.SPECULAR, specular);
        assertEquals(GL11.GL_NEAREST_MIPMAP_NEAREST, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER));
        assertEquals(GL11.GL_NEAREST, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER));

        RenderSystem.texParameteri(id, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        RenderSystem.texParameteri(id, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        format.setupTextureParameters(PBRType.SPECULAR, specular);
        assertEquals(GL11.GL_NEAREST, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER));
        assertEquals(GL11.GL_NEAREST, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER));
    }

    private TestTexture texture() {
        TestTexture texture = new TestTexture(GLSMTextures.glGenTextures());
        textures.add(texture);
        TextureTracker.INSTANCE.trackTexture(texture.getGlTextureId(), texture);
        return texture;
    }

    private static final class TestTexture extends AbstractTexture {
        private final int id;
        private int deletions;
        private Runnable onDelete = () -> {};

        private TestTexture(int id) {
            this.id = id;
        }

        @Override
        public int getGlTextureId() {
            return id;
        }

        @Override
        public void loadTexture(IResourceManager resources) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deleteGlTexture() {
            deletions++;
            onDelete.run();
        }
    }
}

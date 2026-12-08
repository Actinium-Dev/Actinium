package com.dhj.actinium.debug.scene;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureStatus;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.*;

class TextureCaptureGLTest extends GLStateManagerIntegrationFixture {
    @TempDir Path directory;

    @Test void recordsEachSubmittedAllocationWithItsActualTextureAndSubresource() throws Exception {
        installDefaultGlsmConfig();
        Object identity = new Object();
        GLStateManager.bindDisplayContext(identity, context);
        GLStateManager.markSplashComplete("TextureCaptureGLTest");
        List<Integer> textures = new ArrayList<>();
        try (CaptureSession session = CaptureSession.create(directory)) {
            RenderCaptures.install(session);
            session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.ANY, ""),
                EnumSet.of(CaptureEvidence.RESOURCES)));
            session.request(CaptureSession.Mode.NEXT_FRAME);
            session.beginFrame(1, Map::of);
            long contextId = session.graphicsContext(GLStateManager.getBoundContextToken());
            int mutable = texture(textures, GL11.GL_TEXTURE_2D);
            int driverBound = texture(textures, GL11.GL_TEXTURE_2D);
            int cube = texture(textures, GL13.GL_TEXTURE_CUBE_MAP);
            int immutable = texture(textures, GL11.GL_TEXTURE_2D);
            int array = texture(textures, GL30.GL_TEXTURE_2D_ARRAY);
            int directArray = texture(textures, GL30.GL_TEXTURE_2D_ARRAY);
            int volume = texture(textures, GL12.GL_TEXTURE_3D);
            int line = texture(textures, GL11.GL_TEXTURE_1D);
            try (CaptureScope ignored = session.open(new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", "textures")),
                "resource_reload", contextId, false)) {
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, mutable);
                GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 8, 8, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                RenderSystem.textureImage2D(mutable, GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA8, 4, 4, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                ByteBuffer pixel = BufferUtils.createByteBuffer(4).put(new byte[] {11, 22, 33, 44});
                pixel.flip();
                RenderSystem.textureSubImage2D(mutable, GL11.GL_TEXTURE_2D, 0, 0, 0, 1, 1,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, mutable);
                ByteBuffer image = BufferUtils.createByteBuffer(8 * 8 * 4);
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, image);
                assertEquals(pixel.getInt(0), image.getInt(0));
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, driverBound);
                GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 4, 0,
                    GL11.GL_RGBA, GL11.GL_FLOAT, (FloatBuffer) null);
                assertEquals(driverBound, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "mutable");
                GLSMTextures.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, cube);
                for (int face = GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X; face <= GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z; face++) {
                    GLSMTextures.glTexImage2D(face, 0, GL11.GL_RGBA8, 4, 4, 0,
                        GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                }
                assertEquals(driverBound, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "cube");
                RenderSystem.textureSubImage2D(cube, GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X, 0, 0, 0, 1, 1,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(cube, GL11.glGetInteger(GL13.GL_TEXTURE_BINDING_CUBE_MAP));
                assertEquals(driverBound, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                RenderSystem.textureStorage2D(immutable, GL11.GL_TEXTURE_2D, 3, GL11.GL_RGBA8, 8, 8);
                GLSMTextures.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, array);
                GLStateManager.glTexStorage3D(GL30.GL_TEXTURE_2D_ARRAY, 2, GL11.GL_RGBA8, 4, 4, 3);
                GLStateManager.glTextureStorage3D(directArray, 2, GL11.GL_RGBA8, 4, 4, 5);
                RenderSystem.texImage3D(volume, GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, 4, 3, 2, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "storage");
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_1D, line);
                GLSMTextures.glCopyTexImage1D(GL11.GL_TEXTURE_1D, 0, GL11.GL_RGBA8, 0, 0, 8, 0);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, driverBound);
                GLSMTextures.glCopyTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 0, 0, 4, 4, 0);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "copy");
                GLSMTextures.glTexImage2D(GL11.GL_PROXY_TEXTURE_2D, 0, GL11.GL_RGBA8, 8, 8, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            }
            session.endFrame(true);
            assertEquals(CaptureStatus.State.COMPLETE, session.status().state());
            List<JsonObject> records = Files.readAllLines(session.status().file()).stream()
                .map(s -> JsonParser.parseString(s).getAsJsonObject())
                .filter(r -> r.get("type").getAsString().equals("resource"))
                .filter(r -> r.get("action").getAsString().equals("storage")).toList();
            List<JsonObject> mutableEvents = storage(records, mutable);
            assertEquals(List.of(0, 1), mutableEvents.stream().map(r -> r.getAsJsonObject("data").get("level").getAsInt()).toList());
            assertEquals(2, storage(records, driverBound).size());
            assertEquals(6, storage(records, cube).size());
            for (int i = 0; i < 6; i++) {
                assertEquals(GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + i, storage(records, cube).get(i).getAsJsonObject("data").get("target").getAsInt());
            }
            assertEquals(3, storage(records, immutable).getFirst().getAsJsonObject("data").get("levels").getAsInt());
            assertEquals(3, storage(records, array).getFirst().getAsJsonObject("data").get("depth").getAsInt());
            JsonObject direct = storage(records, directArray).getFirst().getAsJsonObject("data");
            assertFalse(direct.has("target"));
            assertEquals(5, direct.get("depth").getAsInt());
            assertTrue(direct.get("immutable").getAsBoolean());
            assertEquals(2, storage(records, volume).getFirst().getAsJsonObject("data").get("depth").getAsInt());
            assertEquals("copy_tex_image_1d", storage(records, line).getFirst().getAsJsonObject("data").get("api").getAsString());
            for (int texture : textures) {
                List<JsonObject> allocations = storage(records, texture);
                long resource = allocations.getFirst().get("resourceId").getAsLong();
                for (int i = 0; i < allocations.size(); i++) {
                    assertEquals(resource, allocations.get(i).get("resourceId").getAsLong());
                    assertEquals(i + 1, allocations.get(i).get("storageGeneration").getAsLong());
                }
            }
            assertEquals(15, records.size());
        } finally {
            textures.forEach(GLSMTextures::glDeleteTextures);
            GLStateManager.retireDisplayContext(identity);
        }
    }

    private static int texture(List<Integer> textures, int target) {
        int texture = GLSMTextures.glGenTextures();
        textures.add(texture);
        GL11.glBindTexture(target, texture);
        return texture;
    }

    private static List<JsonObject> storage(List<JsonObject> records, int name) {
        return records.stream().filter(r -> r.get("nativeName").getAsInt() == name).toList();
    }
}

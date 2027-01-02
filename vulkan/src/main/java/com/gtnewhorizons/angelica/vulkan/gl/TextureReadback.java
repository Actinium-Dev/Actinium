package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import com.gtnewhorizons.angelica.gpu.texture.PackState;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.NumericType;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageFailure;
import com.gtnewhorizons.angelica.vulkan.resource.ImageRegion;
import com.gtnewhorizons.angelica.vulkan.resource.ImageResult;
import com.gtnewhorizons.angelica.vulkan.resource.ImageUploader;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;

final class TextureReadback implements RecorderLayer {

    private static final int HALF_ONE = 0x3C00;
    private static final float MAX_UINT16 = 0xFFFF;
    private static final float MAX_UINT24 = 0xFFFFFF;
    private static final long PIECE_BYTES = StreamingRing.MAX_BYTES / 4;

    private final VulkanSession session;
    private final RecorderState r;
    private final Recorder recorder;
    private final PackState asClient = new PackState();
    private final PackState tight = new PackState();
    final ImageRegion region = new ImageRegion();
    private final StreamingRing.Slice slice = new StreamingRing.Slice();
    private final ScratchBlock scratch = new ScratchBlock();
    private long stencilAt;

    private final ClientLayout client = new ClientLayout();
    private ImageVersion image;
    private FormatInfo info;
    private int format;
    private int type;
    private boolean clamps;
    private int width;
    private int rows;
    private int images;

    TextureReadback(VulkanSession session, RecorderState r) {
        this.session = session;
        this.r = r;
        recorder = r.recorder;
        tight.alignment = 1;
        recorder.addLayer(this);
    }

    void getTextureImage(int texture, int level, int format, int type, ByteBuffer pixels) {
        final TextureObject t = session.textures.get(texture);
        if (t == null || pixels == null) {
            GlErrors.record(GL11.GL_INVALID_OPERATION);
            return;
        }
        try {
            for (int face = 0; face < t.faces(); face++) {
                final int target = t.target == GL13.GL_TEXTURE_CUBE_MAP ? GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face : t.target;
                do {
                    if (!check(t, target, level, format, type) || !checkBase()) return;
                    if (client.end + (t.faces() - 1L) * client.imageStride > pixels.remaining()) {
                        GlErrors.record(GL11.GL_INVALID_OPERATION);
                        return;
                    }
                    final long offset = face * client.imageStride;
                    if (toClient(MemoryUtil.memAddress(pixels) + offset, pixels.remaining() - offset)) break;
                } while (true);
            }
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    void getCompressed(int texture, int target, int level, ByteBuffer pixels) {
        if (target != 0 && !TextureChecks.isFace(target) && !isReadable(target)) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return;
        }
        final TextureObject t = target == 0 ? session.textures.get(texture)
            : session.textures.bound(GLStateManager.ctx(), TextureChecks.objectTarget(target));
        if (t == null || pixels == null) {
            GlErrors.record(GL11.GL_INVALID_OPERATION);
            return;
        }
        if (level < 0 || level >= session.textures.checks.maxLevels(t.target)) {
            GlErrors.record(GL11.GL_INVALID_VALUE);
            return;
        }
        final int first = TextureObject.faceOf(target);
        final int end = target == 0 ? t.faces() : first + 1;
        long offset = 0;
        try {
            for (int face = first; face < end; face++) {
                while (true) {
                    final Level l = t.level(face, level);
                    if (l == null || l.image() == null || !l.format().compressed()) {
                        GlErrors.record(GL11.GL_INVALID_OPERATION);
                        return;
                    }
                    final long bytes = l.format().imageBytes(l.width(), l.height(), l.depth());
                    if (bytes > pixels.remaining() - offset) {
                        GlErrors.record(GL11.GL_INVALID_OPERATION);
                        return;
                    }
                    region.set(l.imageLevel(), l.baseLayer(), TextureObject.layers(t.target, l), 0, 0, 0, l.width(),
                        TextureObject.extentHeight(t.target, l), TextureObject.extentDepth(t.target, l), VK10.VK_IMAGE_ASPECT_COLOR_BIT);
                    final Allocations.Buffer read = read(l.image(), region);
                    if (read == null) continue;
                    try {
                        MemoryUtil.memCopy(read.mapped(), MemoryUtil.memAddress(pixels) + offset, bytes);
                    } finally {
                        session.recorders.releaseReadback(read);
                    }
                    offset += bytes;
                    break;
                }
            }
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    void getTexImage(int target, int level, int format, int type, ByteBuffer pixels) {
        toClient(target, level, format, type, MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels));
    }

    void getTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
        final BufferObject buffer = session.buffers.get(IssuedState.boundBuffer(GLStateManager.ctx(), GL21.GL_PIXEL_PACK_BUFFER));
        try {
            while (check(target, level, format, type)) {
                if (!fits(buffer, pixelBufferOffset) || !checkBase() || toBuffer(buffer, pixelBufferOffset)) return;
            }
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    boolean fits(@Nullable BufferObject buffer, long offset) {
        return buffer != null && client.fits(buffer, offset, false) || GlErrors.reject(GL11.GL_INVALID_OPERATION);
    }

    private void toClient(int target, int level, int format, int type, long pixels, long capacity) {
        try {
            while (check(target, level, format, type)) {
                if (pixels == 0L || !checkBase() || toClient(pixels, capacity)) return;
            }
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    void describe(ImageVersion image, int format, int type, int rowPixels, boolean volume, long cutRows, long cutPixels, boolean clamps) {
        final PixelStoreState store = r.textureUploads.pixelStore.pack(GLStateManager.ctx());
        this.image = image;
        info = image.format();
        this.format = format;
        this.type = type;
        this.clamps = clamps;
        width = region.width;
        rows = region.height;
        images = region.layerCount * region.depth;
        client.set(store, format, type, rowPixels, width, rows, images, volume, cutRows, cutPixels);
        asClient.alignment = store.alignment();
        asClient.rowLength = store.rowLength() > 0 ? store.rowLength() : rowPixels;
        asClient.swapBytes = store.swapBytes();
        tight.swapBytes = store.swapBytes();
    }

    boolean toClient(long pixels, long capacity) {
        final Allocations.Buffer read = readDescribed();
        if (read == null) return false;
        try {
            final boolean whole = client.end <= capacity && client.rowStride <= Integer.MAX_VALUE;
            for (int i = 0; i < images; i++) {
                final long to = client.first + i * client.imageStride;
                if (whole) {
                    pack(read.mapped(), texel(i, 0), rows, asClient, pixels + to);
                    continue;
                }
                for (int row = 0; row < rows; row++) {
                    final long at = to + row * client.rowStride;
                    if (at + (long) width * client.pixelBytes <= capacity) pack(read.mapped(), texel(i, row), 1, tight, pixels + at);
                }
            }
            return true;
        } finally {
            scratch.trim(PIECE_BYTES);
            session.recorders.releaseReadback(read);
        }
    }

    boolean toBuffer(BufferObject buffer, long pixels) {
        if (isCopyLayout(pixels + client.first)) return copyToBuffer(buffer, pixels + client.first);
        final Allocations.Buffer read = readDescribed();
        if (read == null) return false;
        try {
            for (int i = 0; i < images; i++) {
                if (!packToBuffer(buffer, pixels + client.first + i * client.imageStride, read.mapped(), texel(i, 0))) break;
            }
            return true;
        } finally {
            scratch.trim(PIECE_BYTES);
            session.recorders.releaseReadback(read);
        }
    }

    private @Nullable Allocations.Buffer readDescribed() {
        if (info.compressed()) return readDecompressed();
        final Allocations.Buffer read = read(image, region);
        if (read != null && clampsStored()) clamp(read.mapped(), (long) width * rows * images * info.texelBytes(), info.texels().unitBytes());
        return read;
    }

    private @Nullable Allocations.Buffer readDecompressed() {
        // Sampling the original blocks preserves signed RGTC values and floating-point BC6H data.
        final int rgba = info.numeric() == NumericType.UNORM ? GL11.GL_RGBA8 : GL30.GL_RGBA16F;
        final FormatInfo decoded = session.formats.resolve(rgba, VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT);
        final int target = images == 1 ? GL11.GL_TEXTURE_2D : region.depth > 1 ? GL12.GL_TEXTURE_3D : GL30.GL_TEXTURE_2D_ARRAY;
        final ImageResult result = session.images.create("decoded texture", target, decoded, width, rows, images, 1);
        if (result == ImageFailure.OUT_OF_MEMORY) throw new VulkanException("decoded texture", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        if (!(result instanceof ImageVersion output)) throw new UnsupportedOperationException("Cannot decode texture: " + result);
        try {
            if (!r.textureUploads.convert(image, region.level, region.baseLayer, output, 0, 0, region.layerCount)) return null;
            info = output.format();
            region.set(0, 0, output.layers(), 0, 0, 0, width, rows, output.depth(), VK10.VK_IMAGE_ASPECT_COLOR_BIT);
            return read(output, region);
        } finally {
            r.textureUploads.retire(output);
        }
    }

    private boolean clampsStored() {
        return clamps && info.isColor() && info.numeric() == NumericType.FLOAT && (info.glNumeric() == NumericType.UNORM || info.glNumeric() == NumericType.SNORM);
    }

    private static void clamp(long texels, long bytes, int unitBytes) {
        if (unitBytes == Short.BYTES) {
            for (long at = texels; at < texels + bytes; at += Short.BYTES) {
                MemoryUtil.memPutShort(at, (short) Math.clamp(MemoryUtil.memGetShort(at), 0, HALF_ONE));
            }
        } else {
            for (long at = texels; at < texels + bytes; at += Float.BYTES) {
                MemoryUtil.memPutFloat(at, PixelCodec.clamp01(MemoryUtil.memGetFloat(at)));
            }
        }
    }

    private boolean check(int target, int level, int format, int type) {
        return check(null, target, level, format, type);
    }

    private boolean check(@Nullable TextureObject named, int target, int level, int format, int type) {
        if (!TextureChecks.isFace(target) && !isReadable(target)) {
            return GlErrors.reject(GL11.GL_INVALID_ENUM);
        }
        final int objectTarget = TextureChecks.objectTarget(target);
        if (level < 0 || level >= session.textures.checks.maxLevels(objectTarget)) {
            return GlErrors.reject(GL11.GL_INVALID_VALUE);
        }
        final int error = PixelCodec.checkFormatAndType(format, type);
        if (GlErrors.record(error)) return false;
        final TextureObject texture = named != null ? named : session.textures.bound(GLStateManager.ctx(), objectTarget);
        final Level l = texture.level(TextureObject.faceOf(target), level);
        if (l == null || l.isEmpty() || l.image() == null) return false;
        region.set(l.imageLevel(), l.baseLayer(), TextureObject.layers(objectTarget, l), 0, 0, 0, l.width(), TextureObject.extentHeight(objectTarget, l), TextureObject.extentDepth(objectTarget, l), aspects(format));
        final boolean volume = named != null && objectTarget == GL13.GL_TEXTURE_CUBE_MAP || objectTarget == GL12.GL_TEXTURE_3D || objectTarget == GL30.GL_TEXTURE_2D_ARRAY || objectTarget == GL40.GL_TEXTURE_CUBE_MAP_ARRAY;
        describe(l.image(), format, type, l.width(), volume, 0L, 0L, false);
        return true;
    }

    private static boolean isReadable(int target) {
        return switch (target) {
            case GL11.GL_TEXTURE_1D, GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D, GL31.GL_TEXTURE_RECTANGLE, GL30.GL_TEXTURE_1D_ARRAY, GL30.GL_TEXTURE_2D_ARRAY, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> true;
            default -> false;
        };
    }

    private boolean checkBase() {
        final int base = info.baseFormat();
        final boolean matches = switch (format) {
            case GL11.GL_DEPTH_COMPONENT -> base == GL11.GL_DEPTH_COMPONENT || base == GL30.GL_DEPTH_STENCIL;
            case GL11.GL_STENCIL_INDEX -> base == GL11.GL_STENCIL_INDEX || base == GL30.GL_DEPTH_STENCIL;
            case GL30.GL_DEPTH_STENCIL -> base == GL30.GL_DEPTH_STENCIL;
            default -> info.isColor() && PixelCodec.isIntegerFormat(format) == info.isInteger();
        };
        if (!matches) GlErrors.record(GL11.GL_INVALID_OPERATION);
        return matches;
    }

    private long texel(int image, int row) {
        return ((long) image * rows + row) * width;
    }

    static int aspects(int format) {
        return switch (format) {
            case GL11.GL_DEPTH_COMPONENT -> VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
            case GL11.GL_STENCIL_INDEX -> VK10.VK_IMAGE_ASPECT_STENCIL_BIT;
            case GL30.GL_DEPTH_STENCIL -> VK10.VK_IMAGE_ASPECT_DEPTH_BIT | VK10.VK_IMAGE_ASPECT_STENCIL_BIT;
            default -> VK10.VK_IMAGE_ASPECT_COLOR_BIT;
        };
    }

    static int rowsPerPiece(long rowBytes, int rows) {
        return Math.clamp(PIECE_BYTES / rowBytes, 1, rows);
    }

    @Nullable Allocations.Buffer read(ImageVersion image, ImageRegion region) {
        session.recorders.awaitWriters(recorder, image);
        region.offset = 0L;
        region.stencilOffset = ImageUploader.stencilOffset(image.format(), region);
        final Allocations.Buffer readback = session.recorders.acquireReadback(ImageUploader.stagedBytes(image.format(), region));
        boolean waited = false;
        boolean alive = false;
        try {
            alive = recorder.uses().read(image);
            if (alive) {
                final CommandRecorder commands = recorder.commands();
                commands.require(image.image(), image.range(region.level, region.baseLayer, region.layerCount), ImageUse.TRANSFER_SRC);
                final VkCommandBuffer cmd = commands.outsideRendering();
                ImageUploader.copy(cmd, image, region, readback.handle(), true);
                BarrierBatch.afterCopies(cmd);
                session.recorders.waitFor(session.recorders.flush(recorder, "texture read"));
            }
            waited = true;
        } finally {
            if (!waited) session.recorders.retireAfterOpenRecordings(() -> session.recorders.releaseReadback(readback));
        }
        if (!alive) {
            session.recorders.releaseReadback(readback);
            return null;
        }
        stencilAt = region.stencilOffset;
        return readback;
    }

    private void pack(long read, long texel, int count, PackState ps, long to) {
        if (info.isColor()) {
            packColor(info, read + texel * info.texelBytes(), width, count, format, type, clamps, ps, to);
            return;
        }
        final long stencils = read + stencilAt + texel;
        final int vkFormat = info.vkFormat();
        final int depthBytes = (aspects(format) & VK10.VK_IMAGE_ASPECT_DEPTH_BIT) != 0 ? info.copyBytes(VK10.VK_IMAGE_ASPECT_DEPTH_BIT) : 0;
        final long depths = read + texel * depthBytes;
        if (isStoredDepthStencil() && !(ps.swapBytes && PixelCodec.swapUnit(type) != 0)) {
            final long stored = format == GL11.GL_STENCIL_INDEX ? stencils : depths;
            final long rowBytes = (long) width * GLTypes.pixelBytes(format, type);
            final long stride = PixelCodec.rowStride(format, type, width, ps);
            for (int j = 0; j < count; j++) {
                MemoryUtil.memCopy(stored + j * rowBytes, to + j * stride, rowBytes);
            }
            return;
        }
        if (format == GL11.GL_STENCIL_INDEX) {
            PixelCodec.packStencil(stencils, width, width, count, false, type, ps, to);
            return;
        }
        long floats = depths;
        if (isUnorm24(vkFormat) || depthBytes == Short.BYTES) {
            floats = scratch.reserve((long) width * count * Float.BYTES);
            toFloats(vkFormat, depths, width * count, floats);
        }
        final int floatStride = width * Float.BYTES;
        if (format == GL30.GL_DEPTH_STENCIL) PixelCodec.packDepthStencil(floats, stencils, floatStride, width, width, count, false, type, ps, to);
        else PixelCodec.packDepth(floats, floatStride, width, count, false, type, ps, to);
    }

    static boolean isUnorm24(int vkFormat) {
        return vkFormat == VK10.VK_FORMAT_X8_D24_UNORM_PACK32 || vkFormat == VK10.VK_FORMAT_D24_UNORM_S8_UINT;
    }

    private boolean isStoredDepthStencil() {
        return switch (format) {
            case GL11.GL_STENCIL_INDEX -> type == GL11.GL_UNSIGNED_BYTE;
            case GL11.GL_DEPTH_COMPONENT -> type == GL11.GL_UNSIGNED_SHORT && info.copyBytes(VK10.VK_IMAGE_ASPECT_DEPTH_BIT) == Short.BYTES
                || type == GL11.GL_FLOAT && (info.vkFormat() == VK10.VK_FORMAT_D32_SFLOAT || info.vkFormat() == VK10.VK_FORMAT_D32_SFLOAT_S8_UINT);
            default -> false;
        };
    }

    static void toFloats(int vkFormat, long depths, int count, long floats) {
        final boolean sixteen = vkFormat == VK10.VK_FORMAT_D16_UNORM;
        final boolean unorm24 = isUnorm24(vkFormat);
        for (int i = 0; i < count; i++) {
            final float depth;
            if (sixteen) depth = (MemoryUtil.memGetShort(depths + (long) i * Short.BYTES) & 0xFFFF) / MAX_UINT16;
            else if (unorm24) depth = (MemoryUtil.memGetInt(depths + (long) i * Integer.BYTES) & 0xFFFFFF) / MAX_UINT24;
            else depth = MemoryUtil.memGetFloat(depths + (long) i * Float.BYTES);
            MemoryUtil.memPutFloat(floats + (long) i * Float.BYTES, depth);
        }
    }

    void packColor(FormatInfo info, long stored, int width, int count, int format, int type, PackState ps, long to) {
        packColor(info, stored, width, count, format, type, false, ps, to);
    }

    private void packColor(FormatInfo info, long stored, int width, int count, int format, int type, boolean clamps, PackState ps, long to) {
        TexelLayout layout = info.texels();
        long texels = stored;
        if (layout == null) {
            texels = scratch.reserve((long) width * count * TexelLayout.RGBA32_FLOAT.texelBytes());
            layout = PixelCodec.decodeToRgba32(GL11.GL_RGB, GL30.GL_UNSIGNED_INT_5_9_9_9_REV, stored, width * count, texels);
        }
        PixelCodec.packColor(texels, layout, info.baseFormat(), width * layout.texelBytes(), width, count, false, clamps, format, type, ps, to);
    }

    private boolean isCopyLayout(long offset) {
        if (asClient.swapBytes && PixelCodec.swapUnit(type) != 0 || offset % ImageUploader.offsetAlignment(info) != 0L || client.rowStride < (long) width * client.pixelBytes
            || client.rowStride % client.pixelBytes != 0L || images > 1 && client.imageStride < client.rowStride * rows) return false;
        if (!info.isColor()) return isStoredDepthStencil();
        final TexelLayout texels = info.texels();
        return texels != null && texels.matches(format, type) && (info.baseFormat() == GL11.GL_RGBA || info.baseFormat() == texels.glFormat()) && !clampsStored()
            && (!clamps || info.isInteger() || !PixelCodec.clampNeeded(texels.kind(), true, format, type, false));
    }

    private boolean copyToBuffer(BufferObject buffer, long offset) {
        session.recorders.awaitWriters(recorder, image);
        final BufferVersion version = buffer.copyWrite(recorder);
        if (version == null) return true;
        if (!recorder.uses().read(image)) return false;
        final CommandRecorder commands = recorder.commands();
        commands.require(image.image(), image.range(region.level, region.baseLayer, region.layerCount), ImageUse.TRANSFER_SRC);
        final VkCommandBuffer cmd = commands.outsideRendering();
        BarrierBatch.beforeCopies(cmd);
        region.offset = offset;
        region.stencilOffset = offset;
        region.rowLength = rows == 1 && images == 1 ? 0 : Math.toIntExact(client.rowStride / client.pixelBytes);
        region.imageHeight = images > 1 ? Math.toIntExact(client.imageStride / client.rowStride) : 0;
        ImageUploader.copy(cmd, image, region, version.handle(), true);
        BarrierBatch.afterCopies(cmd);
        recorder.worked(1);
        return true;
    }

    private boolean packToBuffer(BufferObject buffer, long offset, long read, long texel) {
        final long rowBytes = (long) width * client.pixelBytes;
        final int rowsPerPiece = rowsPerPiece(rowBytes, rows);
        for (int row = 0; row < rows; row += rowsPerPiece) {
            final int count = Math.min(rowsPerPiece, rows - row);
            recorder.serveRequests();
            final BufferVersion version = buffer.copyWrite(recorder);
            if (version == null) return false;
            recorder.staging().alloc(rowBytes * count, Integer.BYTES, slice);
            pack(read, texel + (long) row * width, count, tight, slice.address());
            final VkCommandBuffer cmd = recorder.commands().outsideRendering();
            BarrierBatch.beforeCopies(cmd);
            copyRows(cmd, version.handle(), offset + row * client.rowStride, client.rowStride, rowBytes, count, row + count == rows);
            BarrierBatch.afterCopies(cmd);
            recorder.worked(1);
        }
        return true;
    }

    private void copyRows(VkCommandBuffer cmd, long buffer, long offset, long rowStride, long rowBytes, int count, boolean top) {
        final boolean tightRows = rowStride == rowBytes;
        final int regions = tightRows ? 1 : count;
        final long kept = tightRows ? rowBytes * count : Math.min(rowBytes, rowStride);
        final long first = scratch.reserve((long) regions * VkBufferCopy.SIZEOF);
        for (int i = 0; i < regions; i++) {
            final long region = first + (long) i * VkBufferCopy.SIZEOF;
            VkBufferCopy.nsrcOffset(region, slice.offset() + i * rowBytes);
            VkBufferCopy.ndstOffset(region, offset + i * rowStride);
            VkBufferCopy.nsize(region, !tightRows && top && i == regions - 1 ? rowBytes : kept);
        }
        VK10.nvkCmdCopyBuffer(cmd, slice.buffer().handle(), buffer, regions, first);
    }

    @Override
    public void destroy() {
        scratch.destroy();
    }
}

package com.gtnewhorizons.angelica.spirv.prewarm;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.util.spvc.Spvc;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.function.Function;

public final class StorePayloads {

    private static final Logger LOG = LogManager.getLogger("Actinium-SPIRV");

    /** Writes one cache payload without taking ownership of the stream. */
    @FunctionalInterface
    public interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private static final class SpvcId {
        static final String VALUE = ShaderCacheIO.libraryId(Spvc.getLibrary());
    }

    private StorePayloads() {}

    public static String spvcId() {
        return SpvcId.VALUE;
    }

    public static byte[] encode(int sizeHint, Writer writer) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream(sizeHint);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writer.write(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    public static <T> @Nullable T decode(byte[] data, Function<ByteBuffer, @Nullable T> reader) {
        try {
            final ByteBuffer in = ByteBuffer.wrap(data);
            final T value = reader.apply(in);
            if (value != null && in.hasRemaining()) throw new IllegalArgumentException("Trailing bytes in shader cache entry");
            return value;
        } catch (RuntimeException e) {
            LOG.warn("Invalid cached shader payload, rebuilding from source", e);
            return null;
        }
    }
}

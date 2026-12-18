package net.coderbot.iris.screenshot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** Implements the Angelica EUPH screenshot format (a1bc8fc1, LGPL-3.0). */
final class SteganographyCodec {
    private static final int MAGIC = 0x45555048; // EUPH
    private static final int HEADER_BYTES = 12;
    static final int TEXT_START_BIT = HEADER_BYTES * Byte.SIZE + 1;
    static final int MAX_TEXT_BYTES = 1 << 20;

    private SteganographyCodec() {
    }

    static byte[] compress(String text) throws IOException {
        byte[] input = text.getBytes(StandardCharsets.UTF_8);
        if (input.length > MAX_TEXT_BYTES) {
            throw new IOException("Shader settings exceed the text size limit");
        }

        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try {
            deflater.setInput(input);
            deflater.finish();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            while (!deflater.finished()) {
                output.write(buffer, 0, deflater.deflate(buffer));
            }
            if (output.size() > MAX_TEXT_BYTES) {
                throw new IOException("Compressed shader settings exceed the payload size limit");
            }
            return output.toByteArray();
        } finally {
            deflater.end();
        }
    }

    static int requiredBits(int compressedLength) {
        return TEXT_START_BIT + compressedLength * Byte.SIZE;
    }

    static void encode(byte[] channel, byte[] compressed) {
        byte[] header = ByteBuffer.allocate(HEADER_BYTES)
                .putInt(MAGIC).putInt(checksum(compressed)).putInt(compressed.length).array();
        writeBits(channel, 0, header);
        channel[TEXT_START_BIT - 1] &= ~1;
        writeBits(channel, TEXT_START_BIT, compressed);
    }

    static int payloadLength(byte[] channel) throws IOException {
        if (channel.length < TEXT_START_BIT) {
            throw new IOException("PNG has too few pixels for embedded shader settings");
        }
        ByteBuffer header = ByteBuffer.wrap(readBits(channel, 0, HEADER_BYTES));
        if (header.getInt(0) != MAGIC) {
            throw new IOException("PNG has no embedded shader settings");
        }
        int length = header.getInt(8);
        if (length <= 0 || length > MAX_TEXT_BYTES) {
            throw new IOException("Invalid embedded shader settings length");
        }
        return length;
    }

    static String decode(byte[] channel) throws IOException {
        int length = payloadLength(channel);
        if (requiredBits(length) > channel.length) {
            throw new IOException("Truncated embedded shader settings");
        }
        byte[] compressed = readBits(channel, TEXT_START_BIT, length);
        int expectedChecksum = ByteBuffer.wrap(readBits(channel, 0, HEADER_BYTES)).getInt(4);
        if (checksum(compressed) != expectedChecksum) {
            throw new IOException("Embedded shader settings checksum mismatch");
        }

        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(compressed);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            while (!inflater.finished()) {
                int count = inflater.inflate(buffer);
                if (count == 0 && !inflater.finished()) {
                    throw new IOException("Truncated or corrupt embedded shader settings");
                }
                if (count > MAX_TEXT_BYTES - output.size()) {
                    throw new IOException("Decompressed shader settings exceed the text size limit");
                }
                output.write(buffer, 0, count);
            }
            if (inflater.getRemaining() != 0) {
                throw new IOException("Trailing data in compressed shader settings");
            }
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(output.toByteArray())).toString();
        } catch (DataFormatException e) {
            throw new IOException("Corrupt compressed shader settings", e);
        } finally {
            inflater.end();
        }
    }

    private static int checksum(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return (int) crc.getValue();
    }

    private static void writeBits(byte[] channel, int index, byte[] data) {
        for (byte value : data) {
            for (int bit = Byte.SIZE - 1; bit >= 0; bit--) {
                channel[index] = (byte) ((channel[index] & ~1) | ((value >>> bit) & 1));
                index++;
            }
        }
    }

    private static byte[] readBits(byte[] channel, int index, int length) {
        byte[] data = new byte[length];
        for (int i = 0; i < length; i++) {
            int value = 0;
            for (int bit = 0; bit < Byte.SIZE; bit++) {
                value = (value << 1) | (channel[index++] & 1);
            }
            data[i] = (byte) value;
        }
        return data;
    }
}

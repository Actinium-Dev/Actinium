package com.gtnewhorizons.angelica.debugger.scene;

import com.google.gson.stream.JsonWriter;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;

/** Streams English JSONL records using explicit serialization of primitive rendering evidence. */
public final class JsonLineCaptureOutputImpl implements CaptureOutput {
    private final Path path;
    private final BufferedWriter writer;

    private JsonLineCaptureOutputImpl(Path path) throws IOException {
        this.path = path.toAbsolutePath();
        Files.createDirectories(this.path.getParent());
        writer = Files.newBufferedWriter(this.path, StandardCharsets.UTF_8,
            StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    /** Produces one unique file for each session without creating directories while disabled. */
    public static CaptureOutputFactory factory(Path directory) {
        return id -> new JsonLineCaptureOutputImpl(directory.resolve("render-" + id + ".jsonl"));
    }

    @Override public Path path() { return path; }

    @Override
    public void append(Map<String, ?> record) throws IOException {
        StringWriter line = new StringWriter();
        try (JsonWriter json = new JsonWriter(line)) {
            json.setSerializeNulls(true);
            write(json, record);
        }
        writer.write(line.toString());
        writer.newLine();
    }

    private static void write(JsonWriter json, Object value) throws IOException {
        if (value == null) json.nullValue();
        else if (value instanceof String text) json.value(text);
        else if (value instanceof Boolean flag) json.value(flag);
        else if (value instanceof Number number) {
            if (!Double.isFinite(number.doubleValue())) throw new IllegalArgumentException("Non-finite capture number");
            json.value(number);
        } else if (value instanceof Map<?, ?> fields) {
            json.beginObject();
            for (var field : fields.entrySet()) {
                if (!(field.getKey() instanceof String name)) throw new IllegalArgumentException("Capture keys must be strings");
                json.name(name);
                write(json, field.getValue());
            }
            json.endObject();
        } else if (value instanceof Iterable<?> values) {
            json.beginArray();
            for (Object element : values) write(json, element);
            json.endArray();
        } else if (value instanceof int[] values) {
            json.beginArray();
            for (int element : values) json.value(element);
            json.endArray();
        } else if (value instanceof long[] values) {
            json.beginArray();
            for (long element : values) json.value(element);
            json.endArray();
        } else if (value instanceof float[] values) {
            json.beginArray();
            for (float element : values) write(json, element);
            json.endArray();
        } else if (value instanceof double[] values) {
            json.beginArray();
            for (double element : values) write(json, element);
            json.endArray();
        } else throw new IllegalArgumentException("Unsupported capture value: " + value.getClass().getName());
    }

    @Override public void flush() throws IOException { writer.flush(); }
    @Override public void close() throws IOException { writer.close(); }
}

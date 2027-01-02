package dhj.embeddedt.embeddium.impl.gui;

import cc.sirrus.modernconfig.api.ConfigFormat;
import cc.sirrus.modernconfig.core.ConfigBackend;
import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.core.io.ParsingMode;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.electronwill.nightconfig.toml.TomlParser;
import com.electronwill.nightconfig.toml.TomlWriter;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSyntaxException;
import org.apache.logging.log4j.LogManager;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Properties;

/** Shared file selection and parsing for early startup and the video options screen. */
public final class GameOptionsFile {
    public static final String FILE_NAME = "actinium-options.toml";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    final Path path;
    private final CommentedConfig toml;
    private boolean migrationPending;

    public GameOptionsFile(Path path) {
        this.path = path;
        this.toml = path.getFileName().toString().endsWith(".toml") ? TomlFormat.newConfig(LinkedHashMap::new) : null;
    }

    /** Reading a startup snapshot must never create or rewrite the user's files. */
    public JsonObject read() throws IOException {
        if (!Files.notExists(path)) {
            if (toml == null) {
                return readJson(path);
            }
            try (Reader reader = Files.newBufferedReader(path)) {
                new TomlParser().parse(reader, toml, ParsingMode.REPLACE);
            }
            return toJsonObject(toml);
        }
        if (!FILE_NAME.equals(path.getFileName().toString())) {
            return new JsonObject();
        }

        Path legacy = path.resolveSibling("actinium-options.json");
        if (Files.notExists(legacy)) {
            legacy = path.resolveSibling("embeddium-options.json");
        }
        JsonObject options = Files.notExists(legacy) ? new JsonObject() : readJson(legacy);
        Path json5 = path.resolveSibling("actinium-options.json5");
        if (Files.notExists(json5)) {
            return options;
        }
        if (!Files.isRegularFile(json5)) {
            throw new IOException("Cannot read legacy options from " + json5);
        }
        if (GameOptionsFile.class.getResource("/cc/sirrus/modernconfig/core/ConfigBackend.class") == null) {
            migrationPending = true;
            LogManager.getLogger(GameOptionsFile.class).warn("Deferring migration of {} until ModernConfig is available", json5);
            return options;
        }
        LegacyJson5.applyStartupOptions(json5, options);
        return options;
    }

    private static JsonObject toJsonObject(UnmodifiableConfig table) {
        JsonObject result = new JsonObject();
        for (var entry : table.entrySet()) {
            result.add(entry.getKey(), toJsonValue(entry.getValue()));
        }
        return result;
    }

    private static JsonElement toJsonValue(Object value) {
        if (value instanceof UnmodifiableConfig child) {
            return toJsonObject(child);
        }
        if (value instanceof List<?> items) {
            JsonArray array = new JsonArray();
            for (Object item : items) {
                array.add(toJsonValue(item));
            }
            return array;
        }
        // TOML dates stay typed in the original table, outside Gson's object mapping.
        return value instanceof TemporalAccessor ? new JsonPrimitive(value.toString()) : GSON.toJsonTree(value);
    }

    private static JsonObject readJson(Path path) throws IOException {
        try (Reader reader = Files.newBufferedReader(path)) {
            JsonObject options = GSON.fromJson(reader, JsonObject.class);
            if (options == null) {
                throw new JsonSyntaxException("Expected a configuration object in " + path);
            }
            return options;
        }
    }

    // Keep ModernConfig out of the early Forge class loader until a legacy JSON5 file needs it.
    private static final class LegacyJson5 {
        private static final List<String> STARTUP_KEYS = List.of("enable_redirector_debug", "enable_redirector_log_spam",
                "enable_redirector_class_dump", "enable_lwjgl_debug", "render_doc", "render_doc_vulkan_layer", "render_doc_path");

        static void applyStartupOptions(Path path, JsonObject options) {
            try (ConfigBackend file = ConfigBackend.create(path, ConfigFormat.JSON5, false)) {
                file.load();
                JsonObject debug = options.has("debug") ? options.getAsJsonObject("debug") : new JsonObject();
                for (String key : STARTUP_KEYS) {
                    Object value = file.get("debug." + key);
                    if (value != null) {
                        debug.add(key, GSON.toJsonTree(value));
                    }
                }
                options.add("debug", debug);
            }
        }
    }

    boolean isMigrationPending() {
        return migrationPending;
    }

    boolean shouldWriteAfterLoad() {
        return toml == null || Files.notExists(path);
    }

    synchronized void write(JsonObject options) throws IOException {
        String contents = toml == null ? GSON.toJson(options) : serializeToml(options);
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), path.getFileName().toString(), ".tmp");
        try {
            Files.writeString(temp, contents);
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private String serializeToml(JsonObject options) throws IOException {
        // Updating the parsed tables retains comments and options supplied by other versions.
        update(toml, options);
        if (toml.contains("advanced.render_backend")) toml.remove("advanced.render_backend_sdl_gpu");
        addMissingComments();
        TomlWriter writer = new TomlWriter();
        writer.setIndent("");
        return writer.writeToString(toml);
    }

    private void addMissingComments() throws IOException {
        Properties comments = new Properties();
        try (var input = GameOptionsFile.class.getResourceAsStream("game-option-comments.properties")) {
            if (input == null) {
                throw new IOException("Missing game-option-comments.properties");
            }
            comments.load(new InputStreamReader(input, StandardCharsets.UTF_8));
        }
        for (String key : comments.stringPropertyNames()) {
            if (toml.contains(key) && toml.getComment(key) == null) {
                toml.setComment(key, " " + comments.getProperty(key));
            }
        }
    }

    private static void update(CommentedConfig table, JsonObject options) {
        for (var entry : options.entrySet()) {
            String key = entry.getKey();
            JsonElement value = entry.getValue();
            if (value.isJsonNull()) {
                table.remove(key);
            } else if (value instanceof JsonObject section) {
                CommentedConfig child = table.get(key);
                if (child == null) {
                    child = table.createSubConfig();
                    table.set(key, child);
                }
                update(child, section);
            } else if (value instanceof JsonPrimitive primitive) {
                table.set(key, scalar(primitive));
            } else {
                var items = new ArrayList<>();
                for (JsonElement item : value.getAsJsonArray()) {
                    items.add(scalar(item.getAsJsonPrimitive()));
                }
                table.set(key, items);
            }
        }
    }

    private static Object scalar(JsonPrimitive value) {
        if (value.isNumber()) {
            return value.getAsNumber();
        }
        return value.isBoolean() ? value.getAsBoolean() : value.getAsString();
    }
}

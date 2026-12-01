package com.dhj.actinium.resourcepack.item;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.item.Item;
import net.minecraft.init.Items;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.model.IModel;
import net.minecraftforge.client.model.ModelLoaderRegistry;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

final class CitModule implements ResourcePackReload.Module<CitModule.Prepared, CitSnapshot> {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/CIT");
    private static final Pattern ITEM_RANGE = Pattern.compile("([0-9]+)-([0-9]+)");
    private static final Comparator<CitRule> SPECIAL_ORDER = Comparator.comparingInt(CitRule::weight).reversed()
        .thenComparing(Comparator.comparingInt(CitRule::priority).reversed())
        .thenComparing(rule -> rule.potionImage() != null && !rule.potionImage().modern())
        .thenComparing(rule -> rule.source().toString());
    private static final Comparator<CitRule> ORDINARY_ORDER = Comparator.comparingInt(CitRule::layer)
        .thenComparing(Comparator.comparingInt(CitRule::weight).reversed())
        .thenComparing(rule -> rule.source().getPath().startsWith("mcpatcher/"))
        .thenComparing(CitRule::sortPath).thenComparing(CitRule::sortName)
        .thenComparing(Comparator.comparingInt(CitRule::priority).reversed()).thenComparing(CitRule::source);
    static final Comparator<CitRule> ORDER = Comparator.comparingInt(CitRule::selectionGroup)
        .thenComparing(CitRule::type).thenComparing((left, right) ->
            (left.potionImage() != null || left.type() == CitRule.Type.ENCHANTMENT ? SPECIAL_ORDER : ORDINARY_ORDER)
                .compare(left, right));

    static final class Prepared {
        final List<CitRule> rules;
        final CitGlint.Settings glintSettings;
        final Map<ResourceLocation, IModel> unbaked = new LinkedHashMap<>();
        final Map<ResourceLocation, IBakedModel> baked = new HashMap<>();
        final Set<Item> variantItems;
        Map<IBakedModel, ModelResourceLocation> baseLocations = Map.of();
        TextureMap atlas;

        Prepared(List<CitRule> rules, CitGlint.Settings glintSettings) {
            this.rules = rules;
            this.glintSettings = glintSettings;
            this.variantItems = CitModelState.variantItems(rules);
        }
    }

    @Override public String option() { return "cit"; }

    @Override public boolean requiresAtlas() { return true; }

    @Override
    public Prepared prepare(ResourcePackIndex index) {
        List<CitRule> rules = new ArrayList<>();
        var armorScales = new CitArmorScale.Loader(index);
        for (ResourceLocation path : index.find(id -> id.getPath().endsWith(".properties")
            && (id.getPath().startsWith("optifine/cit/") || id.getPath().startsWith("mcpatcher/cit/")))) {
            if (path.getPath().startsWith("mcpatcher/")) {
                if (path.getPath().endsWith("/cit.properties")) continue;
                ResourceLocation modern = new ResourceLocation(path.getNamespace(), "optifine/" + path.getPath().substring(10));
                if (index.exists(modern) && index.priority(modern) >= index.priority(path)) continue;
            }
            try {
                rules.add(parse(index, path, index.readProperties(path), armorScales));
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Invalid CIT rule {} in {}: {}", path, index.packName(path), e.getMessage());
            }
        }
        for (ResourceLocation path : index.find(CitAutoPotions::isImagePath)) {
            CitAutoPotions.Image image = CitAutoPotions.parse(path);
            if (image != null) rules.add(CitRule.automaticPotion(path, index.priority(path), image));
        }
        rules.sort(ORDER);
        return new Prepared(List.copyOf(rules), glintSettings(index));
    }

    private static CitGlint.Settings glintSettings(ResourcePackIndex index) {
        ResourceLocation modern = new ResourceLocation("optifine/cit.properties");
        ResourceLocation legacy = new ResourceLocation("mcpatcher/cit.properties");
        if (!index.exists(legacy)) legacy = new ResourceLocation("mcpatcher/cit/cit.properties");
        ResourceLocation path = index.exists(modern) && (!index.exists(legacy) || index.priority(modern) >= index.priority(legacy)) ? modern : legacy;
        if (index.exists(path)) {
            try {
                return CitGlint.Settings.parse(index.readProperties(path), path);
            } catch (IOException | IllegalArgumentException e) {
                LOGGER.warn("Invalid CIT settings {} in {}", path, index.packName(path), e);
            }
        }
        return CitGlint.Settings.DEFAULT;
    }

    private static CitRule parse(ResourcePackIndex index, ResourceLocation path, Properties p, CitArmorScale.Loader armorScales) {
        boolean legacy = path.getPath().startsWith("mcpatcher/");
        String typeName = p.getProperty("type", "item").trim().toUpperCase(Locale.ROOT);
        CitRule.Type type = legacy && typeName.equals("OVERLAY") ? CitRule.Type.ENCHANTMENT : CitRule.Type.valueOf(typeName);
        String stem = path.getPath().substring(path.getPath().lastIndexOf('/') + 1, path.getPath().length() - 11);
        Set<Item> items = items(p.getProperty("items", p.getProperty("matchItems")), type, stem, path);
        List<String> textureKeys = legacy ? List.of("source", "texture", "tile") : List.of("texture", "tile", "source");
        Map<String, ResourceLocation> textures = assets(index, path, p, textureKeys, legacy, type, ".png");
        Map<String, ResourceLocation> models = type == CitRule.Type.ITEM ? assets(index, path, p, List.of("model"), false, type, ".json") : Map.of();
        if (textures.isEmpty() && models.isEmpty()) {
            ResourceLocation implicit = CitPaths.file(path, stem, ".png");
            if (index.exists(implicit)) textures = Map.of("", implicit);
        }
        if (textures.isEmpty() && models.isEmpty()) throw new IllegalArgumentException("No CIT textures or models");
        CitConditions conditions = CitConditions.parse(p, path);
        if (type == CitRule.Type.ENCHANTMENT && !conditions.legacy() && conditions.enchantments() == null) {
            throw new IllegalArgumentException("Missing enchantmentIDs");
        }
        ResourceLocation texture = textures.get("");
        CitGlint glint = null;
        if (type == CitRule.Type.ENCHANTMENT) {
            if (texture == null) throw new IllegalArgumentException("Enchantment rule requires a texture");
            glint = CitGlint.parse(p, texture, path, armorScales.read(p, path, texture), legacy ? 0 : armorScales.textureWidth(texture));
        }
        int layer = 0;
        if (!legacy && type != CitRule.Type.ENCHANTMENT && p.containsKey("layer")) {
            try {
                layer = Integer.parseInt(p.getProperty("layer").trim());
            } catch (NumberFormatException ex) {
                LOGGER.warn("Ignoring layer={} in {}", p.getProperty("layer"), path);
            }
        }
        return new CitRule(path, index.priority(path), Integer.parseInt(p.getProperty("weight", "0").trim()), layer, type,
            items, conditions, textures, models, glint, null);
    }

    private static Set<Item> items(String filter, CitRule.Type type, String stem, ResourceLocation file) {
        if (filter == null) {
            if (type == CitRule.Type.ENCHANTMENT) return Set.of();
            if (type == CitRule.Type.ELYTRA) return Set.of(Items.ELYTRA);
            filter = stem;
        }
        Set<Item> items = new HashSet<>();
        for (String token : filter.trim().split("\\s+")) {
            if (token.isEmpty()) continue;
            var range = ITEM_RANGE.matcher(token);
            if (range.matches()) {
                try {
                    int first = Integer.parseInt(range.group(1));
                    int last = Integer.parseInt(range.group(2));
                    for (Item item : Item.REGISTRY) {
                        int id = Item.getIdFromItem(item);
                        if (id >= Math.min(first, last) && id <= Math.max(first, last)) items.add(item);
                    }
                } catch (NumberFormatException e) {
                    LOGGER.warn("Invalid item interval {} in {}: {}", token, file, e.getMessage());
                }
            } else {
                Item item;
                try {
                    item = token.matches("[0-9]+") ? Item.getItemById(Integer.parseInt(token)) : Item.getByNameOrId(token);
                } catch (IllegalArgumentException e) {
                    LOGGER.warn("Invalid item {} in {}: {}", token, file, e.getMessage());
                    continue;
                }
                if (item == null || item == Items.AIR) LOGGER.warn("Unknown item {} in {}", token, file);
                else items.add(item);
            }
        }
        if (items.isEmpty()) throw new IllegalArgumentException("No matched items");
        return Set.copyOf(items);
    }

    private static Map<String, ResourceLocation> assets(ResourcePackIndex index, ResourceLocation rule, Properties properties,
                                                       List<String> keys, boolean legacy, CitRule.Type type, String extension) {
        Map<String, String> selected = new HashMap<>();
        for (String key : keys) {
            String base = properties.getProperty(key);
            if (base != null && (!legacy || !base.isBlank())) selected.putIfAbsent("", base);
            if (!legacy && !key.equals(keys.getFirst())) continue;
            String prefix = key + ".";
            for (String name : properties.stringPropertyNames()) {
                if (!name.startsWith(prefix) || name.length() == prefix.length()) continue;
                String suffix = name.substring(prefix.length());
                if (legacy) suffix = CitPaths.alternateTextureKey(type, suffix);
                selected.putIfAbsent(suffix, properties.getProperty(name));
            }
        }
        Map<String, ResourceLocation> result = new HashMap<>();
        selected.forEach((key, value) -> {
            ResourceLocation file = CitPaths.file(rule, value, extension);
            if (!index.exists(file)) throw new IllegalArgumentException("Missing " + file);
            result.put(key, file);
        });
        return Map.copyOf(result);
    }

    @Override
    public void registerSprites(Prepared prepared, TextureMap atlas) {
        prepared.atlas = atlas;
        for (CitRule rule : prepared.rules) {
            if (rule.type() != CitRule.Type.ITEM) continue;
            if (rule.potionImage() != null) {
                register(atlas, rule.source());
                CitAutoPotions.registerContents(rule.potionImage(), atlas);
                continue;
            }
            rule.textures().values().forEach(file -> register(atlas, file));
            for (ResourceLocation file : rule.models().values()) {
                if (prepared.unbaked.containsKey(file)) continue;
                try {
                    IModel model = ModelLoaderRegistry.getModel(CitPaths.modelId(file));
                    prepared.unbaked.put(file, model);
                    for (ResourceLocation texture : model.getTextures()) {
                        ResourceLocation source = CitAtlasSprite.source(texture);
                        if (source == null) atlas.registerSprite(texture);
                        else register(atlas, source);
                    }
                } catch (Exception e) {
                    LOGGER.warn("Cannot load CIT model {} from rule {}", file, rule.source(), e);
                }
            }
        }
    }

    private static void register(TextureMap atlas, ResourceLocation file) {
        atlas.setTextureEntry(new CitAtlasSprite(CitAtlasSprite.id(file), file, atlas));
    }

    @Override
    public void modelBake(Prepared prepared, ModelBakeEvent event) {
        if (!prepared.variantItems.isEmpty()) {
            prepared.baseLocations = CitModelState.baseLocations(event.getModelRegistry(), event.getModelManager().getMissingModel());
        }
        prepared.unbaked.forEach((file, model) -> {
            try {
                prepared.baked.put(file, model.bake(model.getDefaultState(), DefaultVertexFormats.ITEM,
                    texture -> prepared.atlas.getAtlasSprite(texture.toString())));
            } catch (RuntimeException e) {
                LOGGER.warn("Cannot bake CIT model {}", file, e);
            }
        });
        for (CitRule rule : prepared.rules) {
            CitAutoPotions.Image image = rule.potionImage();
            if (image == null) continue;
            ResourceLocation file = rule.source();
            try {
                prepared.baked.put(file, CitAutoPotions.bake(image, file, prepared.atlas, event));
            } catch (RuntimeException e) {
                LOGGER.warn("Cannot bake automatic CIT potion model {}", file, e);
            }
        }
    }

    @Override
    public CitSnapshot finish(Prepared prepared, ResourcePackIndex index, TextureMap atlas) {
        Map<ResourceLocation, TextureAtlasSprite> sprites = new HashMap<>();
        for (CitRule rule : prepared.rules) {
            if (rule.type() != CitRule.Type.ITEM) continue;
            for (ResourceLocation file : rule.textures().values()) {
                TextureAtlasSprite sprite = atlas.getAtlasSprite(CitAtlasSprite.id(file).toString());
                if (sprite != atlas.getMissingSprite()) sprites.put(file, sprite);
            }
        }
        List<CitRule> available = prepared.rules.stream()
            .filter(rule -> rule.potionImage() == null || prepared.baked.containsKey(rule.source())).toList();
        return new CitSnapshot(available, new CitGlintRules(available), Map.copyOf(prepared.baked), Map.copyOf(sprites), prepared.glintSettings,
            prepared.variantItems, prepared.baseLocations);
    }
}

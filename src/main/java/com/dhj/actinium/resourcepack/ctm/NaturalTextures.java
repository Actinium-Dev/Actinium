package com.dhj.actinium.resourcepack.ctm;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;

/** Keeps natural texture rules and their transformed quads within one atlas generation. */
final class NaturalTextures {
    private static final ResourceLocation CONFIGURATION = new ResourceLocation("optifine/natural.properties");
    private final Map<TextureAtlasSprite, Rule> rules;

    private NaturalTextures(Map<TextureAtlasSprite, Rule> rules) {
        this.rules = Map.copyOf(rules);
    }

    static Map<ResourceLocation, Rule> prepare(ResourcePackIndex index) {
        if (!index.exists(CONFIGURATION)) {
            return Map.of();
        }
        Map<ResourceLocation, Rule> rules = new HashMap<>();
        try (var input = index.open(CONFIGURATION);
             var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                try {
                    String[] parts = line.split("=", -1);
                    if (parts.length != 2 || parts[0].isBlank()) {
                        throw new IllegalArgumentException("Expected texture=type");
                    }
                    ResourceLocation sprite = new ResourceLocation("minecraft", "blocks/" + parts[0].trim());
                    Rule rule = switch (parts[1].trim()) {
                        case "2" -> new Rule(2, false);
                        case "4" -> new Rule(4, false);
                        case "F" -> new Rule(1, true);
                        case "2F" -> new Rule(2, true);
                        case "4F" -> new Rule(4, true);
                        default -> throw new IllegalArgumentException("Expected 2, 4, F, 2F or 4F");
                    };
                    rules.put(sprite, rule);
                } catch (IllegalArgumentException ex) {
                    CtmRuleTypes.LOGGER.warn("Invalid natural texture line '{}' in {}: {}",
                            line, index.packName(CONFIGURATION), ex.getMessage());
                }
            }
        } catch (IOException ex) {
            CtmRuleTypes.LOGGER.warn("Failed to read natural textures in {}", index.packName(CONFIGURATION), ex);
        }
        return Map.copyOf(rules);
    }

    @Nullable
    static NaturalTextures bake(Map<ResourceLocation, Rule> prepared, TextureMap atlas) {
        Map<TextureAtlasSprite, Rule> rules = new HashMap<>();
        prepared.forEach((id, rule) -> {
            TextureAtlasSprite sprite = atlas.getAtlasSprite(id.toString());
            if (sprite == atlas.getMissingSprite()) {
                CtmRuleTypes.LOGGER.warn("Missing natural texture sprite {}", id);
            } else {
                rules.put(sprite, rule);
            }
        });
        return rules.isEmpty() ? null : new NaturalTextures(rules);
    }

    BakedQuad transform(BakedQuad quad, BlockPos pos) {
        Rule rule = rules.get(quad.getSprite());
        if (rule == null || !quad.getFormat().hasUvOffset(0)) {
            return quad;
        }
        int random = hash(quad.getFace().getIndex() + 37);
        random = hash(random + pos.getX());
        random = hash(random + pos.getZ());
        random = hash(random + pos.getY());
        return rule.transform(quad, random);
    }

    private static int hash(int value) {
        value = value ^ 61 ^ value >> 16;
        value += value << 3;
        value ^= value >> 4;
        value *= 0x27d4eb2d;
        return value ^ value >> 15;
    }

    static final class Rule {
        private final int rotations;
        private final boolean flip;
        private final Map<BakedQuad, BakedQuad[]> cache = new IdentityHashMap<>();

        private Rule(int rotations, boolean flip) {
            this.rotations = rotations;
            this.flip = flip;
        }

        synchronized BakedQuad transform(BakedQuad quad, int random) {
            int rotation = switch (rotations) {
                case 2 -> random & 2;
                case 4 -> random & 3;
                default -> 0;
            };
            boolean flipped = flip && (random & 4) != 0;
            int uv = quad.getFormat().getUvOffsetById(0) / Integer.BYTES;
            int stride = quad.getFormat().getIntegerSize();
            if (rotation != 0 && !fullSprite(quad, uv, stride)) {
                rotation = 0;
            }
            int variant = rotation | (flipped ? 4 : 0);
            if (variant == 0) {
                return quad;
            }
            BakedQuad[] variants = cache.computeIfAbsent(quad, ignored -> new BakedQuad[8]);
            if (variants[variant] == null) {
                int[] original = quad.getVertexData();
                int[] vertices = original.clone();
                int destination = (4 - rotation + (flipped ? 3 : 0)) & 3;
                for (int vertex = 0; vertex < 4; vertex++) {
                    vertices[destination * stride + uv] = original[vertex * stride + uv];
                    vertices[destination * stride + uv + 1] = original[vertex * stride + uv + 1];
                    destination = (destination + (flipped ? -1 : 1)) & 3;
                }
                variants[variant] = new BakedQuad(vertices, quad.getTintIndex(), quad.getFace(), quad.getSprite(),
                        quad.shouldApplyDiffuseLighting(), quad.getFormat());
            }
            return variants[variant];
        }

        private static boolean fullSprite(BakedQuad quad, int uv, int stride) {
            TextureAtlasSprite sprite = quad.getSprite();
            int[] vertices = quad.getVertexData();
            float toleranceU = (sprite.getMaxU() - sprite.getMinU()) / 256;
            float toleranceV = (sprite.getMaxV() - sprite.getMinV()) / 256;
            for (int vertex = 0; vertex < 4; vertex++) {
                float u = Float.intBitsToFloat(vertices[vertex * stride + uv]);
                float v = Float.intBitsToFloat(vertices[vertex * stride + uv + 1]);
                if (Math.abs(u - sprite.getMinU()) >= toleranceU && Math.abs(u - sprite.getMaxU()) >= toleranceU
                        || Math.abs(v - sprite.getMinV()) >= toleranceV && Math.abs(v - sprite.getMaxV()) >= toleranceV) {
                    return false;
                }
            }
            return true;
        }
    }
}

package com.dhj.actinium.resourcepack;

import com.google.common.primitives.Doubles;
import com.google.common.primitives.Ints;
import com.google.common.primitives.Longs;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTPrimitive;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import org.apache.commons.lang3.StringEscapeUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

/** Matches client-side tag paths used by item and random entity properties. */
public final class PackNbtRule implements Predicate<NBTBase> {
    private final String[] path;
    private final Predicate<NBTBase> value;
    private final boolean negated;
    private final boolean legacy;

    private PackNbtRule(String path, Predicate<NBTBase> value, boolean negated, boolean legacy) {
        this.path = legacy ? path.split("\\.") : StringUtils.split(path, '.');
        if (this.path.length == 0) throw new IllegalArgumentException("Empty NBT path");
        this.value = value;
        this.negated = negated;
        this.legacy = legacy;
    }

    public static PackNbtRule parseItem(String path, String text, boolean legacy) {
        boolean negated = !legacy && text.startsWith("!");
        if (negated) text = text.substring(1);
        return new PackNbtRule(path, valueMatcher(text, legacy), negated, legacy);
    }

    public static PackNbtRule parseEntity(String path, String text) {
        boolean negated = text.startsWith("!");
        if (negated) text = text.substring(1);
        boolean raw = text.startsWith("raw:");
        if (raw) text = text.substring(4);
        Predicate<NBTBase> predicate;
        if (text.startsWith("exists:")) {
            switch (text.substring(7)) {
                case "true" -> { }
                case "false" -> negated = !negated;
                default -> throw new IllegalArgumentException("Invalid NBT existence check: " + text);
            }
            predicate = tag -> true;
        } else if (text.startsWith("range:")) {
            String intervals = text.substring(6).replaceAll("\\((-?\\d+)\\)", "$1");
            var ranges = LegacyIntRange.parse(intervals, warning -> { throw new IllegalArgumentException(warning); });
            predicate = tag -> {
                Integer number = Ints.tryParse(asText(tag));
                return number != null && LegacyIntRange.matches(ranges, number);
            };
        } else {
            predicate = valueMatcher(text, false);
        }
        return new PackNbtRule(path, raw ? tag -> predicate.test(new NBTTagString(tag.toString())) : predicate, negated, false);
    }

    private static Predicate<NBTBase> valueMatcher(String text, boolean legacy) {
        int colon = text.indexOf(':');
        String mode = colon < 0 ? "" : text.substring(0, colon);
        boolean regex = mode.equals("regex") || mode.equals("iregex");
        boolean glob = mode.equals("pattern") || mode.equals("ipattern");
        boolean insensitive = mode.equals("iregex") || mode.equals("ipattern");
        String expression = regex || glob ? text.substring(colon + 1) : text;
        if (!legacy) {
            if (insensitive) expression = expression.toLowerCase(Locale.ROOT);
            expression = StringEscapeUtils.unescapeJava(expression);
        }
        Predicate<NBTBase> predicate;
        if (regex || glob) {
            int flags = legacy && insensitive ? Pattern.CASE_INSENSITIVE : 0;
            if (glob && legacy && insensitive) flags |= Pattern.UNICODE_CASE;
            Predicate<String> pattern = glob ? glob(expression, flags, legacy) : Pattern.compile(expression, flags).asMatchPredicate();
            predicate = legacy ? tag -> tag instanceof NBTTagString str && pattern.test(str.getString())
                : tag -> pattern.test(insensitive ? asText(tag).toLowerCase(Locale.ROOT) : asText(tag));
        } else {
            predicate = legacy ? legacyExact(expression) : modernExact(expression);
        }
        return predicate;
    }

    private static Predicate<NBTBase> modernExact(String text) {
        if (text.matches("#[0-9a-f]{6}")) {
            int color = Integer.parseInt(text.substring(1), 16);
            return tag -> tag instanceof NBTTagInt number ? number.getInt() == color : text.equals(asText(tag));
        }
        return tag -> text.equals(asText(tag));
    }

    private static Predicate<NBTBase> legacyExact(String text) {
        String digits = text.matches("\\+[0-9]+") ? text.substring(1) : text;
        Long integer = Longs.tryParse(digits);
        Double decimal = Doubles.tryParse(text.trim());
        return tag -> {
            if (tag instanceof NBTTagString str) return text.equals(str.getString());
            if (!(tag instanceof NBTPrimitive number)) return false;
            return switch (number.getId()) {
                case 1 -> integer != null && integer.byteValue() == number.getByte();
                case 2 -> integer != null && integer.shortValue() == number.getShort();
                case 3 -> integer != null && integer.intValue() == number.getInt();
                case 4 -> integer != null && integer == number.getLong();
                case 5 -> decimal != null && decimal.floatValue() == number.getFloat();
                case 6 -> decimal != null && decimal == number.getDouble();
                default -> false;
            };
        };
    }

    private static String asText(NBTBase tag) {
        if (tag instanceof NBTTagString str) return str.getString();
        if (tag instanceof NBTPrimitive number) {
            return switch (number.getId()) {
                case 5 -> Float.toString(number.getFloat());
                case 6 -> Double.toString(number.getDouble());
                default -> Long.toString(number.getLong());
            };
        }
        return tag.toString();
    }

    private static Predicate<String> glob(String text, int flags, boolean legacy) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '*') regex.append(".*");
            else if (c == '?') regex.append('.');
            else {
                if (legacy && c == '\\' && i + 1 < text.length()) c = text.charAt(++i);
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString(), flags | Pattern.DOTALL).asMatchPredicate();
    }

    @Override
    public boolean test(NBTBase tag) {
        return matches(tag, 0) != negated;
    }

    private boolean matches(NBTBase tag, int part) {
        if (tag == null) return false;
        if (part == path.length) return value.test(tag);
        String key = path[part];
        boolean wildcard = key.equals("*") && (legacy || part == path.length - 1);
        if (tag instanceof NBTTagCompound compound) {
            if (wildcard) {
                for (String child : compound.getKeySet()) if (matches(compound.getTag(child), part + 1)) return true;
                return false;
            }
            return matches(compound.getTag(key), part + 1);
        }
        if (tag instanceof NBTTagList list) {
            if (wildcard) {
                for (int i = 0; i < list.tagCount(); i++) if (matches(list.get(i), part + 1)) return true;
            } else if (!legacy && key.equals("count")) {
                return matches(new NBTTagInt(list.tagCount()), part + 1);
            } else {
                int index = NumberUtils.toInt(key, -1);
                return index >= 0 && index < list.tagCount() && matches(list.get(index), part + 1);
            }
        }
        return false;
    }
}

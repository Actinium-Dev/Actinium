package net.coderbot.iris.shaderpack.option.menu;

import net.coderbot.iris.gui.GuiUtil;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.minecraft.util.text.TextFormatting;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

/** Indexes a pack's translated menu once per settings view, keeping the original editable elements. */
public final class ShaderOptionSearch {
    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, String> paths = new HashMap<>();

    public ShaderOptionSearch(ShaderPack pack) {
        this(pack.getMenuContainer(), (key, fallback) -> GuiUtil.translateOrDefault(fallback, key),
            Objects.requireNonNullElse(pack.getLanguageMap().getTranslations("en_us"), Map.of()));
    }

    ShaderOptionSearch(OptionMenuContainer menu, BiFunction<String, String, String> translate, Map<String, String> english) {
        indexPaths(menu, translate);
        for (OptionMenuOptionElement element : menu.usedOptionElements()) {
            if (!paths.containsKey(element.optionId)) {
                continue;
            }
            String key = "option." + element.optionId;
            String commentKey = key + ".comment";
            entries.add(new Entry(element, normalize(translate.apply(key, "")), normalize(english.getOrDefault(key, "")),
                normalize(element.optionId), normalize(translate.apply(commentKey, sourceComment(element))),
                normalize(english.getOrDefault(commentKey, ""))));
        }
    }

    public List<OptionMenuOptionElement> find(String query) {
        String term = normalize(query);
        if (term.isEmpty()) {
            return List.of();
        }

        // A single Latin letter in descriptions would match most of a large pack's menu.
        boolean prefixOnly = term.length() == 1 && term.charAt(0) < 128;
        List<OptionMenuOptionElement> matches = new ArrayList<>();
        List<OptionMenuOptionElement> names = new ArrayList<>();
        List<OptionMenuOptionElement> ids = new ArrayList<>();
        List<OptionMenuOptionElement> comments = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.name.equals(term) || entry.englishName.equals(term)) {
                matches.add(entry.element);
            } else if (prefixOnly) {
                if (entry.name.startsWith(term) || entry.englishName.startsWith(term) || entry.id.startsWith(term)) {
                    names.add(entry.element);
                }
            } else if (entry.name.contains(term) || entry.englishName.contains(term)) {
                names.add(entry.element);
            } else if (entry.id.contains(term)) {
                ids.add(entry.element);
            } else if (entry.comment.contains(term) || entry.englishComment.contains(term)) {
                comments.add(entry.element);
            }
        }
        matches.addAll(names);
        matches.addAll(ids);
        matches.addAll(comments);
        return matches;
    }

    public String path(String optionId) {
        return paths.getOrDefault(optionId, "");
    }

    private void indexPaths(OptionMenuContainer menu, BiFunction<String, String, String> translate) {
        record Screen(OptionMenuElementScreen menu, String path) {}

        // Breadth-first traversal gives repeated options their shortest visible path.
        var queue = new ArrayDeque<Screen>();
        var visited = new HashSet<String>();
        queue.add(new Screen(menu.mainScreen, ""));
        while (!queue.isEmpty()) {
            Screen current = queue.remove();
            for (OptionMenuElement element : current.menu.elements) {
                if (element instanceof OptionMenuOptionElement option) {
                    paths.putIfAbsent(option.optionId, current.path);
                } else if (element instanceof OptionMenuLinkElement link && visited.add(link.targetScreenId)) {
                    String id = link.targetScreenId;
                    OptionMenuElementScreen child = menu.subScreens.get(id);
                    if (child != null) {
                        String label = TextFormatting.getTextWithoutFormattingCodes(translate.apply("screen." + id, id));
                        label = label.strip().replaceFirst("\\s+>$", "");
                        queue.add(new Screen(child, current.path.isEmpty() ? label : current.path + " > " + label));
                    }
                }
            }
        }
    }

    private static String normalize(String text) {
        return TextFormatting.getTextWithoutFormattingCodes(text).strip().toLowerCase(Locale.ROOT);
    }

    private static String sourceComment(OptionMenuOptionElement element) {
        return switch (element) {
            case OptionMenuBooleanOptionElement toggle -> toggle.option.getComment().orElse("");
            case OptionMenuStringOptionElement choice -> choice.option.getComment().orElse("");
            default -> "";
        };
    }

    private record Entry(OptionMenuOptionElement element, String name, String englishName, String id,
                         String comment, String englishComment) {}
}

package com.dhj.actinium.resourcepack;

import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.apache.commons.lang3.StringEscapeUtils;

/** Compiles direct name conditions used by container GUIs and connected textures. */
public final class PackNameMatcher {
    private PackNameMatcher() {}

    public static Predicate<String> compile(String value, boolean g5) {
        String text = g5 ? value : value.trim();
        if (g5 && text.startsWith("!")) text = text.substring(1);
        int colon = text.indexOf(':');
        String mode = colon < 0 ? "" : text.substring(0, colon);
        boolean glob = mode.equals("pattern") || mode.equals("ipattern");
        boolean insensitive = mode.equals("iregex") || mode.equals("ipattern");
        if (!glob && !mode.equals("regex") && !mode.equals("iregex")) {
            return (g5 ? StringEscapeUtils.unescapeJava(text) : text)::equals;
        }
        String expression = text.substring(colon + 1);
        if (g5 && insensitive) expression = expression.toLowerCase(Locale.ROOT);
        if (g5) expression = StringEscapeUtils.unescapeJava(expression);
        if (glob) expression = Pattern.quote(expression).replace("?", "\\E.\\Q").replace("*", "\\E.*\\Q");
        int flags = !g5 && insensitive ? Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE : 0;
        if (g5 && glob) flags |= Pattern.DOTALL;
        Pattern pattern = Pattern.compile(expression, flags);
        return name -> name != null && pattern.matcher(g5 && insensitive ? name.toLowerCase(Locale.ROOT) : name).matches();
    }
}

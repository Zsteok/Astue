package io.github.zsteok.astue;

import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class RichText {
    private static final Pattern INLINE = Pattern.compile("`([^`]+)`|\\*\\*([^*]+)\\*\\*|\\$([^$]+)\\$");
    private static final String[][] SYMBOLS = {
            {"\\alpha", "α"}, {"\\beta", "β"}, {"\\gamma", "γ"}, {"\\theta", "θ"},
            {"\\pi", "π"}, {"\\sum", "∑"}, {"\\sqrt", "√"}, {"\\times", "×"},
            {"\\leq", "≤"}, {"\\geq", "≥"}
    };

    static CharSequence format(String markdown) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        boolean code = false;
        boolean math = false;
        for (String line : markdown.split("\n", -1)) {
            if (line.startsWith("```")) { code = !code; continue; }
            if (line.trim().equals("$$")) { math = !math; continue; }
            int start = out.length();
            if (code || math) {
                out.append(math ? math(line) : line);
                span(out, new TypefaceSpan("monospace"), start);
                span(out, new ForegroundColorSpan(0xff9ee0ce), start);
            } else {
                int level = 0;
                while (level < line.length() && line.charAt(level) == '#' && level < 6) level++;
                if (level > 0 && level < line.length() && line.charAt(level) == ' ') {
                    inline(out, line.substring(level + 1));
                    span(out, new StyleSpan(Typeface.BOLD), start);
                    span(out, new RelativeSizeSpan(level == 1 ? 1.27f : 1.1f), start);
                } else {
                    inline(out, line.startsWith("- ") ? "• " + line.substring(2) : line);
                }
            }
            out.append("\n");
        }
        return out;
    }

    private static void inline(SpannableStringBuilder out, String text) {
        Matcher matcher = INLINE.matcher(text);
        int position = 0;
        while (matcher.find()) {
            out.append(text.substring(position, matcher.start()));
            int start = out.length();
            if (matcher.group(1) != null) {
                out.append(matcher.group(1));
                span(out, new TypefaceSpan("monospace"), start);
            } else if (matcher.group(2) != null) {
                out.append(matcher.group(2));
                span(out, new StyleSpan(Typeface.BOLD), start);
            } else {
                out.append(math(matcher.group(3)));
                span(out, new TypefaceSpan("monospace"), start);
            }
            position = matcher.end();
        }
        out.append(text.substring(position));
    }

    private static String math(String formula) {
        String text = formula.replaceAll("\\\\frac\\{([^{}]+)}\\{([^{}]+)}", "($1)⁄($2)");
        for (String[] symbol : SYMBOLS) text = text.replace(symbol[0], symbol[1]);
        return text;
    }

    private static void span(SpannableStringBuilder out, Object span, int start) {
        if (start < out.length()) out.setSpan(span, start, out.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
}
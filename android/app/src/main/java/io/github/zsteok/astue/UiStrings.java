package io.github.zsteok.astue;

import android.content.Context;
import android.os.LocaleList;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class UiStrings {
    static final String[] CODES = {"system", "zh-CN", "en", "zh-TW", "ja", "es", "fr", "de"};
    static final String[] NAMES = {"跟随系统语言", "简体中文", "English", "繁體中文", "日本語", "Español", "Français", "Deutsch"};
    private final Map<String, String> translations = new HashMap<>();

    UiStrings(Context context, String choice) {
        String code = resolve(choice, context.getResources().getConfiguration().getLocales());
        if ("zh-CN".equals(code)) return;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open("ui.tsv"), StandardCharsets.UTF_8))) {
            String header = reader.readLine();
            if (header == null) return;
            int column = Arrays.asList(header.split("\t")).indexOf(code);
            if (column < 1) return;
            String row;
            while ((row = reader.readLine()) != null) {
                String[] cells = row.split("\t", -1);
                if (cells.length > column && !cells[column].isEmpty()) translations.put(cells[0], cells[column]);
            }
        } catch (IOException error) {
            android.util.Log.w("Astue", "Could not load UI language", error);
        }
    }

    private static String resolve(String choice, LocaleList locales) {
        if (!"system".equals(choice) && Arrays.asList(CODES).contains(choice)) return choice;
        for (int i = 0; i < locales.size(); i++) {
            Locale locale = locales.get(i);
            String language = locale.getLanguage();
            if ("zh".equals(language)) {
                String country = locale.getCountry();
                return "Hant".equals(locale.getScript()) || "TW".equals(country) || "HK".equals(country)
                        || "MO".equals(country) ? "zh-TW" : "zh-CN";
            }
            if (Arrays.asList(CODES).contains(language)) return language;
        }
        return "zh-CN";
    }

    String text(String source) { return translations.getOrDefault(source, source); }
}

package com.example.blocklettergame;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

public class TranslationLoader {
    private static Map<String, String> translations = Collections.emptyMap();

    public static void load() {
        try (InputStream is = TranslationLoader.class.getResourceAsStream("/assets/blocklettergame/lang/ru_ru.json")) {
            if (is == null) {
                BlockLetterGame.LOGGER.error("ru_ru.json не найден в ресурсах мода!");
                return;
            }
            InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8);
            translations = new Gson().fromJson(reader, new TypeToken<Map<String, String>>() {}.getType());
            BlockLetterGame.LOGGER.info("Загружено {} переводов из ru_ru.json", translations.size());
        } catch (Exception e) {
            BlockLetterGame.LOGGER.error("Не удалось загрузить ru_ru.json", e);
        }
    }

    public static Map<String, String> getAll() {
        return translations;
    }
}

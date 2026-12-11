package com.example.blocklettergame;

import java.util.*;

public class LetterSelector {
    public static String pickRandomLetter() {
        Set<Character> availableLetters = new HashSet<>();
        Map<String, String> translations = TranslationLoader.getAll();

        for (Map.Entry<String, String> entry : translations.entrySet()) {
            // Берём только переводы блоков (исключаем меню, предметы и т.д.)
            if (!entry.getKey().startsWith("block.minecraft.")) {
                continue;
            }
            String name = entry.getValue();
            if (name != null && !name.isEmpty()) {
                char c = Character.toUpperCase(name.charAt(0));
                if ((c >= 'А' && c <= 'Я') || c == 'Ё') {
                    availableLetters.add(c);
                }
            }
        }

        if (availableLetters.isEmpty()) {
            return null;
        }

        List<Character> list = new ArrayList<>(availableLetters);
        Collections.shuffle(list, new Random());
        return String.valueOf(list.get(0));
    }
}

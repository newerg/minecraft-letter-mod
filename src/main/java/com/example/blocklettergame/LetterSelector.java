package com.example.blocklettergame;

import net.minecraft.locale.Language;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public class LetterSelector {
    private static final Map<Character, Integer> LETTER_WEIGHTS = Map.ofEntries(
            Map.entry('Д', 22), Map.entry('К', 22), Map.entry('П', 22), Map.entry('С', 22),
            Map.entry('З', 20), Map.entry('Б', 20),
            Map.entry('В', 18), Map.entry('Г', 18), Map.entry('Л', 18), Map.entry('Т', 18),
            Map.entry('Е', 11), Map.entry('М', 11), Map.entry('О', 11),
            Map.entry('Р', 9),  Map.entry('У', 8),  Map.entry('Ш', 8),
            Map.entry('А', 7),  Map.entry('Н', 6),  Map.entry('Ж', 6),  Map.entry('Ч', 6),
            Map.entry('Ф', 2),  Map.entry('И', 2),  Map.entry('Ц', 2),
            Map.entry('Х', 1),  Map.entry('Э', 1),  Map.entry('Я', 1)
    );

    // Хранит буквы последних 5 раундов
    private static final ArrayDeque<Character> RECENT_LETTERS = new ArrayDeque<>();
    private static final int NO_REPEAT_ROUNDS = 5;

    public static String pickSmartLetterForAll(List<ServerPlayer> players) {
        Map<String, String> translations = TranslationLoader.getAll();
        Set<Character> validBlockLetters = new HashSet<>();

        for (Map.Entry<String, String> entry : translations.entrySet()) {
            if (!entry.getKey().startsWith("block.minecraft.")) continue;
            String name = entry.getValue();
            if (name == null || name.isEmpty()) name = Language.getInstance().getOrDefault(entry.getKey(), "");
            if (!name.isEmpty()) {
                char c = Character.toUpperCase(name.charAt(0));
                if (LETTER_WEIGHTS.containsKey(c)) validBlockLetters.add(c);
            }
        }

        Collection<Character> basePool = validBlockLetters.isEmpty() ? LETTER_WEIGHTS.keySet() : validBlockLetters;
        List<Character> filteredPool = new ArrayList<>();
        for (char c : basePool) {
            if (!RECENT_LETTERS.contains(c)) filteredPool.add(c);
        }
        if (filteredPool.isEmpty()) filteredPool.addAll(basePool);

        int totalWeight = 0;
        for (char c : filteredPool) totalWeight += LETTER_WEIGHTS.getOrDefault(c, 1);

        int roll = ThreadLocalRandom.current().nextInt(totalWeight);
        int current = 0;
        for (char c : filteredPool) {
            current += LETTER_WEIGHTS.getOrDefault(c, 1);
            if (roll < current) {
                RECENT_LETTERS.addLast(c);
                if (RECENT_LETTERS.size() > NO_REPEAT_ROUNDS) RECENT_LETTERS.removeFirst();
                return String.valueOf(c);
            }
        }

        return "Д";
    }
}


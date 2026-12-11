package com.example.blocklettergame;

import net.minecraft.locale.Language;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;

public class LetterSelector {
    private static final Random RANDOM = new Random();

    // Веса букв: чем выше число, тем чаще выпадает буква
    private static final Map<Character, Integer> LETTER_WEIGHTS = Map.ofEntries(
            // Очень частые (основные блоки мира и базовый крафт)
            Map.entry('Д', 18), // Дёрн, Дуб, Доски, Дверь
            Map.entry('К', 18), // Камень, Кровать, Костёр, Кнопка
            Map.entry('П', 18), // Песок, Плита, Печь, Песчаник
            Map.entry('С', 18), // Сундук, Ступеньки, Стекло, Снег, Сланец
            Map.entry('З', 16), // Земля, Забор, Золотой блок
            Map.entry('Б', 16), // Булыжник, Берёза, Бедрок, Бочка
            Map.entry('В', 14), // Верстак, Вода, Воронка
            Map.entry('Г', 14), // Гравий, Глина, Гранит, Грязь
            Map.entry('Л', 14), // Листва, Люк, Лестница, Лёд, Лава
            Map.entry('Т', 14), // Трава, Табличка, Тёмный дуб, Тыква

            // Средние (биомы, руды, крафт)
            Map.entry('А', 9),  // Акация, Андезит, Арбуз
            Map.entry('Е', 9),  // Ель, Еловые доски
            Map.entry('М', 9),  // Мак, Мох, Медный блок, Маяк
            Map.entry('О', 9),  // Обсидиан, Одуванчик, Ограждение
            Map.entry('Р', 8),  // Рельсы, Раздатчик, Рыхлый снег
            Map.entry('У', 7),  // Угольный блок, Улей
            Map.entry('Ш', 7),  // Шерсть, Шалкеровый ящик
            Map.entry('Ж', 6),  // Железный блок, Железная решётка
            Map.entry('Н', 6),  // Незерак, Наковальня, Нилий
            Map.entry('Ч', 6),  // Чернит, Череп

            // Редкие (выпадают изредка для остроты, невозможные Ъ/Ы/Ь/Ю исключены)
            Map.entry('Ф', 3),  // Факел, Фиолетовый бетон
            Map.entry('И', 3),  // Изумрудный блок, Искажённый стебель
            Map.entry('Ц', 2),  // Цепь, Цветочный горшок
            Map.entry('Х', 2),  // Хорус, Хвойная листва
            Map.entry('Э', 1),  // Эндерняк, Электрические рельсы
            Map.entry('Я', 1)   // Якорь возрождения
    );

    public static String pickSmartLetterForAll(List<ServerPlayer> players) {
        Map<String, String> translations = TranslationLoader.getAll();
        Set<Character> validBlockLetters = new HashSet<>();

        // Проверяем по словарю, что на букву реально существуют блоки в игре
        for (Map.Entry<String, String> entry : translations.entrySet()) {
            if (!entry.getKey().startsWith("block.minecraft.")) continue;
            String name = entry.getValue();
            if (name == null || name.isEmpty()) name = Language.getInstance().getOrDefault(entry.getKey(), "");
            if (!name.isEmpty()) {
                char c = Character.toUpperCase(name.charAt(0));
                if (LETTER_WEIGHTS.containsKey(c)) {
                    validBlockLetters.add(c);
                }
            }
        }

        // Если словарь ещё не подгрузился, используем весь взвешенный список
        Collection<Character> pool = validBlockLetters.isEmpty() ? LETTER_WEIGHTS.keySet() : validBlockLetters;

        int totalWeight = 0;
        for (char c : pool) {
            totalWeight += LETTER_WEIGHTS.getOrDefault(c, 1);
        }

        int roll = RANDOM.nextInt(totalWeight);
        int current = 0;
        for (char c : pool) {
            current += LETTER_WEIGHTS.getOrDefault(c, 1);
            if (roll < current) {
                return String.valueOf(c);
            }
        }

        return "Д";
    }
}

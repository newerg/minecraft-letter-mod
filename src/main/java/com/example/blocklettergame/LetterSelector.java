package com.example.blocklettergame;

import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

public class LetterSelector {
    private static final Random RANDOM = new Random();

    private static String getRussianName(String key, Map<String, String> translations) {
        String name = translations.get(key);
        if (name != null && !name.isEmpty()) return name;
        String fallback = Language.getInstance().getOrDefault(key, "");
        return fallback.isEmpty() ? null : fallback;
    }

    public static String pickSmartLetterForAll(List<ServerPlayer> players) {
        Map<Character, Integer> nearbyWeights = new HashMap<>();
        Map<String, String> translations = TranslationLoader.getAll();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (ServerPlayer player : players) {
            if (!player.isAlive() || player.isSpectator()) continue;

            ServerLevel level = (ServerLevel) player.level();
            BlockPos center = player.blockPosition();

            int minY = Math.max(level.getMinY(), center.getY() - 8);
            int maxY = Math.min(level.getMaxY(), center.getY() + 10);

            for (int y = minY; y <= maxY; y++) {
                for (int x = center.getX() - 12; x <= center.getX() + 12; x++) {
                    for (int z = center.getZ() - 12; z <= center.getZ() + 12; z++) {
                        pos.set(x, y, z);
                        BlockState state = level.getBlockState(pos);
                        if (state.isAir()) continue;

                        String name = getRussianName(state.getBlock().getDescriptionId(), translations);
                        if (name != null && !name.isEmpty()) {
                            char c = Character.toUpperCase(name.charAt(0));
                            if ((c >= 'А' && c <= 'Я') || c == 'Ё') {
                                nearbyWeights.merge(c, 1, Integer::sum);
                            }
                        }
                    }
                }
            }

            for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                ItemStack stack = player.getInventory().getItem(i);
                if (!stack.isEmpty() && stack.getItem() instanceof BlockItem blockItem) {
                    String name = getRussianName(blockItem.getBlock().getDescriptionId(), translations);
                    if (name != null && !name.isEmpty()) {
                        char c = Character.toUpperCase(name.charAt(0));
                        if ((c >= 'А' && c <= 'Я') || c == 'Ё') {
                            nearbyWeights.merge(c, 40, Integer::sum);
                        }
                    }
                }
            }
        }

        if (!nearbyWeights.isEmpty() && RANDOM.nextInt(100) < 80) {
            int totalWeight = 0;
            for (int w : nearbyWeights.values()) {
                totalWeight += w;
            }
            int roll = RANDOM.nextInt(totalWeight);
            int current = 0;
            for (Map.Entry<Character, Integer> entry : nearbyWeights.entrySet()) {
                current += entry.getValue();
                if (roll < current) {
                    return String.valueOf(entry.getKey());
                }
            }
        }

        List<Character> commonLetters = List.of('Д', 'З', 'К', 'П', 'С', 'Б', 'Е', 'В', 'Г', 'Т', 'Л', 'М', 'О', 'Р', 'У', 'Ш');
        return String.valueOf(commonLetters.get(RANDOM.nextInt(commonLetters.size())));
    }
}

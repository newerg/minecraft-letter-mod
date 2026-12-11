package com.example.blocklettergame;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

public class GameManager {
    private enum Phase {
        IDLE,
        WAITING_SCAN,
        SCAN_AND_REMOVE,
        WAITING_RESTORE,
        RESTORING
    }

    private static final int SILENT_CLIENT_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    private static final List<UUID> activePlayers = new ArrayList<>();
    private static long intervalTicks = 1200;
    private static long tickCounter = 0;

    private static Phase currentPhase = Phase.IDLE;
    private static int phaseTimer = 0;
    private static String currentLetter = null;
    private static char targetChar = ' ';
    private static ServerLevel level = null;
    private static BlockPos scanCenterPos = null;

    private static int currentLayerY = 0;
    private static final Map<Integer, List<BlockEntry>> savedLayers = new HashMap<>();

    private record BlockEntry(BlockPos pos, BlockState state) {}

    private static Component createStopButton() {
        return Component.literal(" [СТОП]")
                .withStyle(style -> style
                        .withColor(ChatFormatting.RED)
                        .withBold(true)
                        .withClickEvent(new ClickEvent.RunCommand("/gamestop"))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("Нажмите, чтобы остановить игру и вернуть блоки"))));
    }

    public static void start(ServerPlayer player, long interval) {
        stop();
        activePlayers.add(player.getUUID());
        intervalTicks = interval;
        tickCounter = 0;
        currentPhase = Phase.IDLE;

        Component msg = Component.literal("§a[Игра] Запущена! Первый раунд через " + (interval / 20.0) + " сек.")
                .append(createStopButton());
        player.sendSystemMessage(msg);
    }

    public static void stop() {
        restoreAllImmediately();
        savedLayers.clear();
        activePlayers.clear();
        currentPhase = Phase.IDLE;
        phaseTimer = 0;
        tickCounter = 0;
        currentLetter = null;
    }

    private static void restoreAllImmediately() {
        if (level != null && !savedLayers.isEmpty()) {
            for (List<BlockEntry> entries : savedLayers.values()) {
                for (BlockEntry entry : entries) {
                    level.setBlock(entry.pos(), entry.state(), SILENT_CLIENT_FLAGS);
                }
            }
        }
        savedLayers.clear();
    }

    public static void tick(MinecraftServer server) {
        if (activePlayers.isEmpty()) return;

        ServerPlayer player = server.getPlayerList().getPlayer(activePlayers.get(0));
        if (player == null) {
            stop();
            return;
        }

        // Если игрок умер во время активного раунда — сразу возвращаем все блоки
        if (currentPhase != Phase.IDLE && !player.isAlive()) {
            restoreAllImmediately();
            currentPhase = Phase.IDLE;
            phaseTimer = 0;
            tickCounter = 0;
            player.sendSystemMessage(Component.literal("§e[Игра] Вы погибли — блоки восстановлены!"));
            return;
        }

        switch (currentPhase) {
            case IDLE -> {
                tickCounter++;
                if (tickCounter >= intervalTicks) {
                    startRound(player);
                }
            }
            case WAITING_SCAN -> {
                phaseTimer--;
                if (phaseTimer <= 0) {
                    level = (ServerLevel) player.level();
                    scanCenterPos = player.blockPosition();
                    savedLayers.clear();
                    currentLayerY = level.getMinY();
                    currentPhase = Phase.SCAN_AND_REMOVE;
                }
            }
            case SCAN_AND_REMOVE -> {
                processScanAndRemoveLayer();
            }
            case WAITING_RESTORE -> {
                phaseTimer--;
                if (phaseTimer <= 0) {
                    currentLayerY = level.getMinY();
                    currentPhase = Phase.RESTORING;
                }
            }
            case RESTORING -> {
                processRestoreLayer();
            }
        }
    }

    private static void startRound(ServerPlayer player) {
        level = (ServerLevel) player.level();

        currentLetter = LetterSelector.pickRandomLetter();
        if (currentLetter == null) {
            player.sendSystemMessage(Component.literal("§c[Ошибка] Не найдены буквы в словаре!"));
            stop();
            return;
        }
        targetChar = Character.toUpperCase(currentLetter.charAt(0));

        Component title = Component.literal("§eБуква: §l" + currentLetter);
        player.connection.send(new ClientboundSetTitleTextPacket(title));

        Component chatMsg = Component.literal("§e[Игра] Загадана буква §l" + currentLetter + "§r§e! Блоки исчезнут через 5 сек.")
                .append(createStopButton());
        player.sendSystemMessage(chatMsg);

        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 1.0f, 1.0f);

        currentPhase = Phase.WAITING_SCAN;
        phaseTimer = 100; // 5 секунд до исчезновения (100 тиков)
        tickCounter = 0;
    }

    private static String resolveRussianName(String key, Map<String, String> translations) {
        String name = translations.get(key);
        if (name != null && !name.isEmpty()) {
            return name;
        }
        String fallback = Language.getInstance().getOrDefault(key, "");
        return fallback.isEmpty() ? null : fallback;
    }

    private static void processScanAndRemoveLayer() {
        int maxY = level.getMaxY();
        // Обрабатываем строго по 4 уровня высоты за тик (без фризов и просадок FPS)
        int targetY = Math.min(currentLayerY + 3, maxY);

        int minX = scanCenterPos.getX() - 25;
        int maxX = scanCenterPos.getX() + 25;
        int minZ = scanCenterPos.getZ() - 25;
        int maxZ = scanCenterPos.getZ() + 25;

        Map<String, String> translations = TranslationLoader.getAll();
        BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();

        for (int y = currentLayerY; y <= targetY; y++) {
            List<BlockEntry> layerEntries = new ArrayList<>();
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    mutablePos.set(x, y, z);
                    BlockState state = level.getBlockState(mutablePos);
                    if (state.isAir()) continue;

                    String key = state.getBlock().getDescriptionId();
                    String name = resolveRussianName(key, translations);
                    if (name == null || name.isEmpty() || Character.toUpperCase(name.charAt(0)) != targetChar) {
                        BlockPos immutablePos = mutablePos.immutable();
                        layerEntries.add(new BlockEntry(immutablePos, state));
                        level.setBlock(immutablePos, Blocks.AIR.defaultBlockState(), SILENT_CLIENT_FLAGS);
                    }
                }
            }
            if (!layerEntries.isEmpty()) {
                savedLayers.put(y, layerEntries);
            }
        }

        currentLayerY = targetY + 1;
        if (currentLayerY > maxY) {
            currentPhase = Phase.WAITING_RESTORE;
            phaseTimer = 200; // 10 секунд до возврата блоков (200 тиков)
        }
    }

    private static void processRestoreLayer() {
        int maxY = level.getMaxY();
        int targetY = Math.min(currentLayerY + 3, maxY);

        for (int y = currentLayerY; y <= targetY; y++) {
            List<BlockEntry> entries = savedLayers.get(y);
            if (entries != null) {
                for (BlockEntry entry : entries) {
                    level.setBlock(entry.pos(), entry.state(), SILENT_CLIENT_FLAGS);
                }
            }
        }

        currentLayerY = targetY + 1;
        if (currentLayerY > maxY) {
            savedLayers.clear();
            currentPhase = Phase.IDLE;
            tickCounter = 0;
        }
    }
}

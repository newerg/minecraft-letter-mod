package com.example.blocklettergame;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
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
        REMOVING,
        WAITING_RESTORE,
        RESTORING
    }

    private static final List<UUID> activePlayers = new ArrayList<>();
    private static long intervalTicks = 1200;
    private static long tickCounter = 0;

    private static Phase currentPhase = Phase.IDLE;
    private static int phaseTimer = 0;
    private static String currentLetter = null;
    private static BlockPos centerPos = null;
    private static ServerLevel level = null;

    private static int currentLayerY = 0;
    private static final Map<Integer, List<BlockEntry>> savedLayers = new HashMap<>();

    private record BlockEntry(BlockPos pos, BlockState state) {}

    public static void start(ServerPlayer player, long interval) {
        stop();
        activePlayers.add(player.getUUID());
        intervalTicks = interval;
        tickCounter = 0;
        currentPhase = Phase.IDLE;
        BlockLetterGame.LOGGER.info("Игра запущена для {} с интервалом {} тиков", player.getName().getString(), interval);
    }

    public static void stop() {
        if (level != null && !savedLayers.isEmpty()) {
            for (List<BlockEntry> entries : savedLayers.values()) {
                for (BlockEntry entry : entries) {
                    level.setBlock(entry.pos(), entry.state(), Block.UPDATE_NONE | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
                }
            }
        }
        savedLayers.clear();
        activePlayers.clear();
        currentPhase = Phase.IDLE;
        phaseTimer = 0;
        tickCounter = 0;
        BlockLetterGame.LOGGER.info("Игра остановлена.");
    }

    public static void tick(MinecraftServer server) {
        if (activePlayers.isEmpty()) return;

        switch (currentPhase) {
            case IDLE -> {
                tickCounter++;
                if (tickCounter >= intervalTicks) {
                    startRound(server);
                }
            }
            case WAITING_SCAN -> {
                phaseTimer--;
                if (phaseTimer <= 0) {
                    prepareScanAndStartRemoval();
                }
            }
            case REMOVING -> {
                processRemovalLayer();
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

    private static void startRound(MinecraftServer server) {
        ServerPlayer player = server.getPlayerList().getPlayer(activePlayers.get(0));
        if (player == null) {
            stop();
            return;
        }

        level = (ServerLevel) player.level();
        centerPos = player.blockPosition();

        currentLetter = LetterSelector.pickRandomLetter();
        if (currentLetter == null) {
            BlockLetterGame.LOGGER.warn("Не удалось найти подходящую букву.");
            tickCounter = 0;
            return;
        }

        Component title = Component.literal("Буква: " + currentLetter);
        player.connection.send(new ClientboundSetTitleTextPacket(title));

        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 1.0f, 1.0f);

        currentPhase = Phase.WAITING_SCAN;
        phaseTimer = 100; // 5 секунд (100 тиков)
        tickCounter = 0;
    }

    private static void prepareScanAndStartRemoval() {
        if (level == null || centerPos == null) {
            currentPhase = Phase.IDLE;
            return;
        }

        savedLayers.clear();
        int minY = level.getMinY();
        int maxY = level.getMaxY();
        int minX = centerPos.getX() - 10;
        int maxX = centerPos.getX() + 10;
        int minZ = centerPos.getZ() - 10;
        int maxZ = centerPos.getZ() + 10;

        Map<String, String> translations = TranslationLoader.getAll();
        char targetChar = Character.toUpperCase(currentLetter.charAt(0));

        for (int y = minY; y <= maxY; y++) {
            List<BlockEntry> layerEntries = new ArrayList<>();
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir()) continue;

                    String key = state.getBlock().getDescriptionId();
                    String name = translations.get(key);
                    if (name == null || name.isEmpty() || Character.toUpperCase(name.charAt(0)) != targetChar) {
                        layerEntries.add(new BlockEntry(pos, state));
                    }
                }
            }
            if (!layerEntries.isEmpty()) {
                savedLayers.put(y, layerEntries);
            }
        }

        currentLayerY = minY;
        currentPhase = Phase.REMOVING;
    }

    private static void processRemovalLayer() {
        int maxY = level.getMaxY();
        int targetY = Math.min(currentLayerY + 19, maxY);

        for (int y = currentLayerY; y <= targetY; y++) {
            List<BlockEntry> entries = savedLayers.get(y);
            if (entries != null) {
                for (BlockEntry entry : entries) {
                    level.setBlock(entry.pos(), Blocks.AIR.defaultBlockState(), Block.UPDATE_NONE | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
                }
            }
        }

        currentLayerY = targetY + 1;
        if (currentLayerY > maxY) {
            currentPhase = Phase.WAITING_RESTORE;
            phaseTimer = 200; // 10 секунд (200 тиков) после исчезновения
        }
    }

    private static void processRestoreLayer() {
        int maxY = level.getMaxY();
        int targetY = Math.min(currentLayerY + 19, maxY);

        for (int y = currentLayerY; y <= targetY; y++) {
            List<BlockEntry> entries = savedLayers.get(y);
            if (entries != null) {
                for (BlockEntry entry : entries) {
                    level.setBlock(entry.pos(), entry.state(), Block.UPDATE_NONE | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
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

package com.example.blocklettergame;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import java.util.*;

public class GameManager {
    private enum Phase { IDLE, WAITING_SCAN, SCAN_AND_REMOVE, WAITING_RESTORE, RESTORING }

    private static final int SILENT_CLIENT_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final int RADIUS = 15;
    private static final int HEIGHT_ABOVE = 20;
    private static final int LAYERS_PER_TICK = 8;

    private static boolean gameRunning = false;
    private static long intervalTicks = 1200;
    private static long tickCounter = 0;
    private static Phase currentPhase = Phase.IDLE;
    private static int phaseTimer = 0;
    private static String currentLetter = null;
    private static char targetChar = ' ';

    private static final Map<Block, Boolean> blockMatchCache = new IdentityHashMap<>();

    private static class DimensionZone {
        final ServerLevel level;
        final List<BlockPos> centers = new ArrayList<>();
        final ArrayDeque<Integer> layerQueue = new ArrayDeque<>();
        final Map<Integer, Map<BlockPos, BlockState>> savedLayers = new HashMap<>();

        DimensionZone(ServerLevel level) { this.level = level; }

        void buildLayerQueue(int startY) {
            layerQueue.clear();
            int minY = level.getMinY(), maxY = Math.min(level.getMaxY(), startY + HEIGHT_ABOVE);
            int clampedY = Math.max(minY, Math.min(maxY, startY));
            layerQueue.add(clampedY);
            for (int offset = 1; clampedY - offset >= minY || clampedY + offset <= maxY; offset++) {
                if (clampedY - offset >= minY) layerQueue.add(clampedY - offset);
                if (clampedY + offset <= maxY) layerQueue.add(clampedY + offset);
            }
        }
    }

    private static final List<DimensionZone> activeZones = new ArrayList<>();

    private static Component createStopButton() {
        return Component.literal(" [СТОП]").withStyle(s -> s
                .withColor(ChatFormatting.RED).withBold(true)
                .withClickEvent(new ClickEvent.RunCommand("/gamestop"))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Остановить игру и вернуть блоки"))));
    }

    public static void start(ServerPlayer starter, long interval) {
        stop();
        gameRunning = true;
        intervalTicks = interval;
        Component msg = Component.literal("§a[Игра] Запущена для всех! Первый раунд через " + (interval / 20.0) + " сек.").append(createStopButton());
        ((ServerLevel) starter.level()).getServer().getPlayerList().broadcastSystemMessage(msg, false);
    }

    public static void stop() {
        restoreAllImmediately();
        activeZones.clear();
        blockMatchCache.clear();
        gameRunning = false;
        currentPhase = Phase.IDLE;
        phaseTimer = 0;
        tickCounter = 0;
        currentLetter = null;
    }

    private static void restoreAllImmediately() {
        for (DimensionZone zone : activeZones) {
            for (Map<BlockPos, BlockState> layerMap : zone.savedLayers.values()) {
                for (Map.Entry<BlockPos, BlockState> e : layerMap.entrySet()) {
                    zone.level.setBlock(e.getKey(), e.getValue(), SILENT_CLIENT_FLAGS);
                }
            }
            zone.savedLayers.clear();
            zone.layerQueue.clear();
        }
    }

    private static void freezeFallingBlocks() {
        for (DimensionZone z : activeZones) {
            for (BlockPos c : z.centers) {
                AABB box = new AABB(c.getX() - RADIUS - 2, z.level.getMinY(), c.getZ() - RADIUS - 2, c.getX() + RADIUS + 2, z.level.getMaxY(), c.getZ() + RADIUS + 2);
                for (FallingBlockEntity entity : z.level.getEntitiesOfClass(FallingBlockEntity.class, box)) {
                    BlockPos snapPos = entity.blockPosition();
                    BlockState state = entity.getBlockState();
                    entity.discard();
                    if (z.level.getBlockState(snapPos).isAir() && state.getBlock() instanceof FallingBlock) {
                        z.level.setBlock(snapPos, state, SILENT_CLIENT_FLAGS);
                    }
                }
            }
        }
    }

    private static boolean hasAliveParticipants(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.isAlive() && !p.isSpectator()) return true;
        }
        return false;
    }

    public static void tick(MinecraftServer server) {
        if (!gameRunning) return;
        List<ServerPlayer> allPlayers = server.getPlayerList().getPlayers();
        if (allPlayers.isEmpty()) { stop(); return; }

        if (currentPhase != Phase.IDLE && !hasAliveParticipants(server)) {
            restoreAllImmediately();
            activeZones.clear();
            currentPhase = Phase.IDLE;
            phaseTimer = 0;
            tickCounter = 0;
            server.getPlayerList().broadcastSystemMessage(Component.literal("§e[Игра] Все погибли — блоки восстановлены!"), false);
            return;
        }

        if (currentPhase == Phase.SCAN_AND_REMOVE || currentPhase == Phase.WAITING_RESTORE || currentPhase == Phase.RESTORING) {
            freezeFallingBlocks();
        }

        switch (currentPhase) {
            case IDLE -> { if (++tickCounter >= intervalTicks) startRound(server); }
            case WAITING_SCAN -> {
                if (phaseTimer == 60 || phaseTimer == 40 || phaseTimer == 20) {
                    for (ServerPlayer p : allPlayers) {
                        ((ServerLevel) p.level()).playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.PLAYERS, 1.0f, 1.5f);
                    }
                }
                if (--phaseTimer <= 0) {
                    prepareMultiPlayerZones(allPlayers);
                    currentPhase = activeZones.isEmpty() ? Phase.IDLE : Phase.SCAN_AND_REMOVE;
                    tickCounter = 0;
                }
            }
            case SCAN_AND_REMOVE -> processScanAndRemoveLayer();
            case WAITING_RESTORE -> {
                if (--phaseTimer <= 0) {
                    for (DimensionZone z : activeZones) z.buildLayerQueue(z.centers.isEmpty() ? 64 : z.centers.get(0).getY());
                    currentPhase = Phase.RESTORING;
                }
            }
            case RESTORING -> processRestoreLayer();
        }
    }

    private static void startRound(MinecraftServer server) {
        List<ServerPlayer> allPlayers = server.getPlayerList().getPlayers();
        if (!hasAliveParticipants(server)) { tickCounter = 0; return; }

        currentLetter = LetterSelector.pickSmartLetterForAll(allPlayers);
        if (currentLetter == null) { stop(); return; }
        targetChar = Character.toUpperCase(currentLetter.charAt(0));
        blockMatchCache.clear();

        Component title = Component.literal("§eБуква: §l" + currentLetter);
        Component sub = Component.literal("§75 секунд!");
        Component chat = Component.literal("§e[Игра] Общая буква §l" + currentLetter + "§r§e! Встаньте на блок с этой буквы (5 сек).").append(createStopButton());

        for (ServerPlayer p : allPlayers) {
            p.connection.send(new ClientboundSetTitleTextPacket(title));
            p.connection.send(new ClientboundSetSubtitleTextPacket(sub));
            p.sendSystemMessage(chat);
            ((ServerLevel) p.level()).playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 1.0f, 1.0f);
        }
        currentPhase = Phase.WAITING_SCAN;
        phaseTimer = 100;
        tickCounter = 0;
    }

    private static void prepareMultiPlayerZones(List<ServerPlayer> players) {
        activeZones.clear();
        Map<ServerLevel, DimensionZone> byLevel = new HashMap<>();
        for (ServerPlayer p : players) {
            if (!p.isAlive() || p.isSpectator()) continue;
            ServerLevel lvl = (ServerLevel) p.level();
            byLevel.computeIfAbsent(lvl, DimensionZone::new).centers.add(p.blockPosition());
        }
        for (DimensionZone z : byLevel.values()) {
            int avgY = 0;
            for (BlockPos pos : z.centers) avgY += pos.getY();
            z.buildLayerQueue(avgY / z.centers.size());
            activeZones.add(z);
        }
    }

    private static boolean isBlockMatching(Block block, Map<String, String> translations) {
        Boolean cached = blockMatchCache.get(block);
        if (cached != null) return cached;
        String key = block.getDescriptionId();
        String name = translations.get(key);
        if (name == null || name.isEmpty()) name = Language.getInstance().getOrDefault(key, "");
        boolean match = !name.isEmpty() && Character.toUpperCase(name.charAt(0)) == targetChar;
        blockMatchCache.put(block, match);
        return match;
    }

    private static void processScanAndRemoveLayer() {
        Map<String, String> translations = TranslationLoader.getAll();
BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
boolean anyLeft = false;
for (DimensionZone z : activeZones) {
for (int step = 0; step < LAYERS_PER_TICK && !z.layerQueue.isEmpty(); step++) {
int y = z.layerQueue.poll();
Map<BlockPos, BlockState> layerMap = z.savedLayers.computeIfAbsent(y, k -> new HashMap<>());
for (BlockPos c : z.centers) {
for (int x = c.getX() - RADIUS; x <= c.getX() + RADIUS; x++) {
for (int zz = c.getZ() - RADIUS; zz <= c.getZ() + RADIUS; zz++) {
pos.set(x, y, zz);
BlockState state = z.level.getBlockState(pos);
if (state.isAir() || isBlockMatching(state.getBlock(), translations)) continue;
BlockPos imm = pos.immutable();
layerMap.putIfAbsent(imm, state);
z.level.setBlock(imm, Blocks.AIR.defaultBlockState(), SILENT_CLIENT_FLAGS);
}
}
}
}
if (!z.layerQueue.isEmpty()) anyLeft = true;
}
if (!anyLeft) { currentPhase = Phase.WAITING_RESTORE; phaseTimer = 200; }
}
private static void processRestoreLayer() {
boolean anyLeft = false;
for (DimensionZone z : activeZones) {
for (int step = 0; step < LAYERS_PER_TICK && !z.layerQueue.isEmpty(); step++) {
int y = z.layerQueue.poll();
Map<BlockPos, BlockState> layerMap = z.savedLayers.get(y);
if (layerMap != null) {
for (Map.Entry<BlockPos, BlockState> e : layerMap.entrySet()) {
z.level.setBlock(e.getKey(), e.getValue(), SILENT_CLIENT_FLAGS);
}
}
}
if (!z.layerQueue.isEmpty()) anyLeft = true;
}
if (!anyLeft) { restoreAllImmediately(); activeZones.clear(); currentPhase = Phase.IDLE; tickCounter = 0; }
}
}

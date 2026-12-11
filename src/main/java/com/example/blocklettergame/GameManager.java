package com.example.blocklettergame;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Clearable;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.util.ProblemReporter;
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

    private record SavedBlock(BlockState state, CompoundTag blockEntityTag) {}

    private static final Map<Block, Boolean> blockMatchCache = new IdentityHashMap<>();
    private static final Map<ResourceKey<Level>, Map<BlockPos, SavedBlock>> globalBackup = new HashMap<>();
    private static final Map<UUID, ServerPlayer.RespawnConfig> savedRespawns = new HashMap<>();

    private static class PlayerZone {
        final UUID playerId;
        final ServerLevel level;
        final BlockPos center;
        final ArrayDeque<Integer> layerQueue = new ArrayDeque<>();
        final List<BlockPos> ownedPositions = new ArrayList<>();
        final Map<BlockPos, BlockState> suspendedFragileBlocks = new HashMap<>();

        PlayerZone(UUID playerId, ServerLevel level, BlockPos center) {
            this.playerId = playerId;
            this.level = level;
            this.center = center;
            buildLayerQueue();
        }

        void buildLayerQueue() {
            layerQueue.clear();
            int minY = level.getMinY(), maxY = Math.min(level.getMaxY(), center.getY() + HEIGHT_ABOVE);
            int clampedY = Math.max(minY, Math.min(maxY, center.getY()));
            layerQueue.add(clampedY);
            for (int offset = 1; clampedY - offset >= minY || clampedY + offset <= maxY; offset++) {
                if (clampedY - offset >= minY) layerQueue.add(clampedY - offset);
                if (clampedY + offset <= maxY) layerQueue.add(clampedY + offset);
            }
        }

        void restoreNow(Set<BlockPos> protectedPositions) {
            Map<BlockPos, SavedBlock> dimBackup = globalBackup.get(level.dimension());
            if (dimBackup != null) {
                for (BlockPos pos : ownedPositions) {
                    if (protectedPositions.contains(pos)) continue;
                    SavedBlock saved = dimBackup.remove(pos);
                    if (saved != null) restoreSingleBlock(level, pos, saved);
                }
            }
            ownedPositions.clear();
            suspendedFragileBlocks.clear();
            layerQueue.clear();
        }
    }

    private static final Map<UUID, PlayerZone> activeZones = new LinkedHashMap<>();

    private static void restoreSingleBlock(ServerLevel level, BlockPos pos, SavedBlock saved) {
        level.setBlock(pos, saved.state(), SILENT_CLIENT_FLAGS);
        if (saved.blockEntityTag() != null) {
            BlockEntity be = level.getBlockEntity(pos);
            if (be != null) {
                be.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved.blockEntityTag()));
                be.setChanged();
            }
        }
    }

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
        restoreAllImmediately(null);
        activeZones.clear();
        globalBackup.clear();
        savedRespawns.clear();
        blockMatchCache.clear();
        gameRunning = false;
        currentPhase = Phase.IDLE;
        phaseTimer = 0;
        tickCounter = 0;
        currentLetter = null;
    }

    private static void restoreAllImmediately(MinecraftServer server) {
        for (PlayerZone zone : activeZones.values()) zone.restoreNow(Collections.emptySet());
        if (server != null) {
            for (Map.Entry<ResourceKey<Level>, Map<BlockPos, SavedBlock>> dimEntry : globalBackup.entrySet()) {
                ServerLevel lvl = server.getLevel(dimEntry.getKey());
                if (lvl != null) {
                    for (Map.Entry<BlockPos, SavedBlock> e : dimEntry.getValue().entrySet()) {
                        restoreSingleBlock(lvl, e.getKey(), e.getValue());
                    }
                }
            }
        }
        globalBackup.clear();
    }

    private static void keepBlocksSuspended() {
        for (PlayerZone z : activeZones.values()) {
            AABB box = new AABB(z.center.getX() - RADIUS - 2, z.level.getMinY(), z.center.getZ() - RADIUS - 2, z.center.getX() + RADIUS + 2, z.level.getMaxY(), z.center.getZ() + RADIUS + 2);
            for (FallingBlockEntity entity : z.level.getEntitiesOfClass(FallingBlockEntity.class, box)) {
                BlockPos snapPos = entity.blockPosition();
                BlockState state = entity.getBlockState();
                entity.discard();
                if (z.level.getBlockState(snapPos).isAir() && state.getBlock() instanceof FallingBlock) {
                    z.level.setBlock(snapPos, state, SILENT_CLIENT_FLAGS);
                }
            }
            for (Map.Entry<BlockPos, BlockState> entry : z.suspendedFragileBlocks.entrySet()) {
                BlockPos pos = entry.getKey();
                BlockState expected = entry.getValue();
                if (!z.level.getBlockState(pos).is(expected.getBlock())) {
                    z.level.setBlock(pos, expected, SILENT_CLIENT_FLAGS);
                    for (ItemEntity item : z.level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1.5))) {
                        if (item.getAge() <= 2) item.discard();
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

        // Восстанавливаем сохранённую кровать/точку возрождения, если она слетела при смерти во время раунда
        for (ServerPlayer p : allPlayers) {
            ServerPlayer.RespawnConfig savedRespawn = savedRespawns.get(p.getUUID());
            if (savedRespawn != null && p.getRespawnConfig() == null) {
                p.setRespawnPosition(savedRespawn, false);
            }
        }

        if (!activeZones.isEmpty()) {
            List<UUID> deadPlayers = new ArrayList<>();
            for (UUID id : activeZones.keySet()) {
                ServerPlayer p = server.getPlayerList().getPlayer(id);
                if (p == null || !p.isAlive()) deadPlayers.add(id);
            }
            if (!deadPlayers.isEmpty()) {
                Set<BlockPos> aliveProtected = new HashSet<>();
                for (Map.Entry<UUID, PlayerZone> entry : activeZones.entrySet()) {
                    if (!deadPlayers.contains(entry.getKey())) aliveProtected.addAll(entry.getValue().ownedPositions);
                }
                for (UUID deadId : deadPlayers) {
                    PlayerZone deadZone = activeZones.remove(deadId);
                    if (deadZone != null) deadZone.restoreNow(aliveProtected);
                }
            }
            if (activeZones.isEmpty() && currentPhase != Phase.IDLE && currentPhase != Phase.WAITING_SCAN) {
                restoreAllImmediately(server);
                savedRespawns.clear();
                currentPhase = Phase.IDLE;
                phaseTimer = 0;
                tickCounter = 0;
return;
}
}
if (currentPhase == Phase.SCAN_AND_REMOVE || currentPhase == Phase.WAITING_RESTORE || currentPhase == Phase.RESTORING) {
keepBlocksSuspended();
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
restoreAllImmediately(server);
activeZones.clear();
savedRespawns.clear();
for (ServerPlayer p : allPlayers) {
if (p.isAlive() && !p.isSpectator()) {
if (p.getRespawnConfig() != null) savedRespawns.put(p.getUUID(), p.getRespawnConfig());
activeZones.put(p.getUUID(), new PlayerZone(p.getUUID(), (ServerLevel) p.level(), p.blockPosition()));
}
}
currentPhase = activeZones.isEmpty() ? Phase.IDLE : Phase.SCAN_AND_REMOVE;
tickCounter = 0;
}
}
case SCAN_AND_REMOVE -> processScanAndRemoveLayer();
case WAITING_RESTORE -> {
if (--phaseTimer <= 0) {
for (PlayerZone z : activeZones.values()) z.buildLayerQueue();
currentPhase = Phase.RESTORING;
}
}
case RESTORING -> processRestoreLayer(server);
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
for (PlayerZone z : activeZones.values()) {
Map<BlockPos, SavedBlock> dimBackup = globalBackup.computeIfAbsent(z.level.dimension(), k -> new HashMap<>());
for (int step = 0; step < LAYERS_PER_TICK && !z.layerQueue.isEmpty(); step++) {
int y = z.layerQueue.poll();
for (int x = z.center.getX() - RADIUS; x <= z.center.getX() + RADIUS; x++) {
for (int zz = z.center.getZ() - RADIUS; zz <= z.center.getZ() + RADIUS; zz++) {
pos.set(x, y, zz);
BlockState state = z.level.getBlockState(pos);
if (state.isAir()) continue;
BlockPos imm = pos.immutable();
if (isBlockMatching(state.getBlock(), translations)) {
if (!state.canOcclude() || state.getBlock() instanceof BedBlock) {
z.suspendedFragileBlocks.putIfAbsent(imm, state);
}
continue;
}
if (!dimBackup.containsKey(imm)) {
CompoundTag tag = null;
BlockEntity be = z.level.getBlockEntity(imm);
if (be != null) {
tag = be.saveWithFullMetadata(z.level.registryAccess());
if (be instanceof Clearable clearable) clearable.clearContent();
}
dimBackup.put(imm, new SavedBlock(state, tag));
}
z.ownedPositions.add(imm);
z.level.setBlock(imm, Blocks.AIR.defaultBlockState(), SILENT_CLIENT_FLAGS);
}
}
}
if (!z.layerQueue.isEmpty()) anyLeft = true;
}
if (!anyLeft) { currentPhase = Phase.WAITING_RESTORE; phaseTimer = 200; }
}
private static void processRestoreLayer(MinecraftServer server) {
boolean anyLeft = false;
for (PlayerZone z : activeZones.values()) {
Map<BlockPos, SavedBlock> dimBackup = globalBackup.get(z.level.dimension());
for (int step = 0; step < LAYERS_PER_TICK && !z.layerQueue.isEmpty(); step++) {
int y = z.layerQueue.poll();
if (dimBackup != null) {
for (int x = z.center.getX() - RADIUS; x <= z.center.getX() + RADIUS; x++) {
for (int zz = z.center.getZ() - RADIUS; zz <= z.center.getZ() + RADIUS; zz++) {
BlockPos p = new BlockPos(x, y, zz);
SavedBlock saved = dimBackup.remove(p);
if (saved != null) restoreSingleBlock(z.level, p, saved);
}
}
}
}
if (!z.layerQueue.isEmpty()) anyLeft = true;
}
if (!anyLeft) {
restoreAllImmediately(server);
activeZones.clear();
savedRespawns.clear();
currentPhase = Phase.IDLE;
tickCounter = 0;
}
}
}

java
package deulmod.potato;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class DuelStorage {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public record SpawnPos(String dimension, double x, double y, double z, float yaw, float pitch) {
        public ResourceKey<Level> worldKey() {
            return ResourceKey.create(Registries.DIMENSION, Identifier.parse(dimension));
        }
    }

    public record BlockCoord(int x, int y, int z) {
        public BlockPos toBlockPos() {
            return new BlockPos(x, y, z);
        }
    }

    public static class ArenaData {
        public SpawnPos pos1;
        public SpawnPos pos2;
        public BlockCoord bound1;
        public BlockCoord bound2;
    }

    public static final Map<String, ArenaData> ARENAS = new HashMap<>();
    public static final Map<UUID, Integer> ELO = new HashMap<>();
    public static SpawnPos LOBBY_SPAWN = null;
    private static Path dataDir;

    public static void load(MinecraftServer server) {
        dataDir = server.getWorldPath(LevelResource.ROOT).resolve("pvpduel");
        try {
            Files.createDirectories(dataDir.resolve("kits"));
            Files.createDirectories(dataDir.resolve("player_kits"));
            Files.createDirectories(dataDir.resolve("schematics"));
            Files.createDirectories(dataDir.resolve("backups"));

            Path stateFile = dataDir.resolve("data.json");
            if (Files.exists(stateFile)) {
                JsonObject root = JsonParser.parseString(Files.readString(stateFile)).getAsJsonObject();
                if (root.has("lobby")) LOBBY_SPAWN = GSON.fromJson(root.get("lobby"), SpawnPos.class);
                if (root.has("arenas")) {
                    JsonObject arenasObj = root.getAsJsonObject("arenas");
                    for (String key : arenasObj.keySet()) {
                        ARENAS.put(key, GSON.fromJson(arenasObj.get(key), ArenaData.class));
                    }
                }
                if (root.has("elo")) {
                    JsonObject eloObj = root.getAsJsonObject("elo");
                    for (String uuid : eloObj.keySet()) {
                        ELO.put(UUID.fromString(uuid), eloObj.get(uuid).getAsInt());
                    }
                }
            }
        } catch (Exception e) {
            PotatocatSDuelMod.LOGGER.error("Failed to load PvP Duel data", e);
        }
    }

    public static void save(MinecraftServer server) {
        if (dataDir == null) return;
        try {
            JsonObject root = new JsonObject();
            if (LOBBY_SPAWN != null) root.add("lobby", GSON.toJsonTree(LOBBY_SPAWN));
            JsonObject arenasObj = new JsonObject();
            ARENAS.forEach((k, v) -> arenasObj.add(k, GSON.toJsonTree(v)));
            root.add("arenas", arenasObj);

            JsonObject eloObj = new JsonObject();
            ELO.forEach((uuid, rating) -> eloObj.addProperty(uuid.toString(), rating));
            root.add("elo", eloObj);

            Files.writeString(dataDir.resolve("data.json"), GSON.toJson(root));
        } catch (Exception e) {
            PotatocatSDuelMod.LOGGER.error("Failed to save PvP Duel data", e);
        }
    }

    public static int getElo(UUID uuid) {
        return ELO.computeIfAbsent(uuid, k -> 1000);
    }

    public static boolean hasDiskBackup(UUID uuid) {
        return dataDir != null && Files.exists(dataDir.resolve("backups").resolve(uuid + ".nbt"));
    }

    public static void saveInventoryBackup(ServerPlayer player) {
        try {
            CompoundTag root = new CompoundTag();
            ListTag items = new ListTag();
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                ItemStack stack = player.getInventory().getItem(i);
                if (!stack.isEmpty()) {
                    CompoundTag entry = new CompoundTag();
                    entry.putByte("Slot", (byte) i);
                    ItemStack.CODEC.encodeStart(player.registryAccess().createSerializationContext(NbtOps.INSTANCE), stack)
                        .result().ifPresent(tag -> entry.put("Item", tag));
                    items.add(entry);
                }
            }
            root.put("Items", items);
            root.putString("GameMode", player.gameMode.getGameModeForPlayer().getName());
            root.putString("Dim", player.level().dimension().identifier().toString());
            root.putDouble("X", player.getX());
            root.putDouble("Y", player.getY());
            root.putDouble("Z", player.getZ());
            root.putFloat("Yaw", player.getYRot());
            root.putFloat("Pitch", player.getXRot());
            NbtIo.writeCompressed(root, dataDir.resolve("backups").resolve(player.getUUID() + ".nbt"));
        } catch (Exception e) {
            PotatocatSDuelMod.LOGGER.error("Failed to backup player inventory", e);
        }
    }

    public static SpawnPos restoreInventoryBackup(ServerPlayer player) {
        Path file = dataDir.resolve("backups").resolve(player.getUUID() + ".nbt");
        if (!Files.exists(file)) return null;
        try {
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            player.getInventory().clearContent();
            ListTag items = root.getListOrEmpty("Items");
            for (int i = 0; i < items.size(); i++) {
                CompoundTag entry = items.getCompoundOrEmpty(i);
                int slot = entry.getByteOr("Slot", (byte) 0) & 255;
                entry.getCompound("Item").flatMap(itemTag ->
                    ItemStack.CODEC.parse(player.registryAccess().createSerializationContext(NbtOps.INSTANCE), itemTag).result()
                ).ifPresent(stack -> player.getInventory().setItem(slot, stack));
            }
            GameType gm = GameType.byName(root.getStringOr("GameMode", "survival"), GameType.SURVIVAL);
            player.setGameMode(gm);
            player.containerMenu.broadcastChanges();

            SpawnPos pos = new SpawnPos(
                root.getStringOr("Dim", "minecraft:overworld"),
                root.getDoubleOr("X", player.getX()),
                root.getDoubleOr("Y", player.getY()),
                root.getDoubleOr("Z", player.getZ()),
                root.getFloatOr("Yaw", 0f),
                root.getFloatOr("Pitch", 0f)
            );
            Files.deleteIfExists(file);
            return pos;
        } catch (Exception e) {
            PotatocatSDuelMod.LOGGER.error("Failed to restore player inventory", e);
            return null;
        }
    }

    public static void saveKit(String kitName, ServerPlayer player) throws Exception {
        CompoundTag root = new CompoundTag();
        ListTag items = new ListTag();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty()) {
                CompoundTag entry = new CompoundTag();
                entry.putByte("Slot", (byte) i);
                ItemStack.CODEC.encodeStart(player.registryAccess().createSerializationContext(NbtOps.INSTANCE), stack)
                    .result().ifPresent(tag -> entry.put("Item", tag));
                items.add(entry);
            }
        }
        root.put("Items", items);
        NbtIo.writeCompressed(root, dataDir.resolve("kits").resolve(kitName.toLowerCase() + ".nbt"));
    }

    public static void savePlayerKitLayout(UUID uuid, String kitName, ItemStack[] slots) throws Exception {
        Path playerDir = dataDir.resolve("player_kits").resolve(uuid.toString());
        Files.createDirectories(playerDir);
        CompoundTag root = new CompoundTag();
        ListTag items = new ListTag();
        MinecraftServer server = DuelManager.getServer();
        if (server == null) return;

        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != null && !slots[i].isEmpty()) {
                CompoundTag entry = new CompoundTag();
                entry.putByte("Slot", (byte) i);
                ItemStack.CODEC.encodeStart(server.registryAccess().createSerializationContext(NbtOps.INSTANCE), slots[i])
                    .result().ifPresent(tag -> entry.put("Item", tag));
                items.add(entry);
            }
        }
        root.put("Items", items);
        NbtIo.writeCompressed(root, playerDir.resolve(kitName.toLowerCase() + ".nbt"));
    }

    public static void deletePlayerKitLayout(UUID uuid, String kitName) {
        try {
Use code with caution.
Files.deleteIfExists(dataDir.resolve("player_kits").resolve(uuid.toString()).resolve(kitName.toLowerCase() + ".nbt"));
} catch (Exception ignored) {}
}
public static ItemStack[] readKitItems(String kitName, UUID playerUuid, MinecraftServer server) {
ItemStack[] result = new ItemStack[45];
Arrays.fill(result, ItemStack.EMPTY);
Path customFile = playerUuid != null ? dataDir.resolve("player_kits").resolve(playerUuid.toString()).resolve(kitName.toLowerCase() + ".nbt") : null;
Path defaultFile = dataDir.resolve("kits").resolve(kitName.toLowerCase() + ".nbt");
Path chosen = (customFile != null && Files.exists(customFile)) ? customFile : defaultFile;
if (!Files.exists(chosen)) return result;
try {
CompoundTag root = NbtIo.readCompressed(chosen, NbtAccounter.unlimitedHeap());
ListTag items = root.getListOrEmpty("Items");
for (int i = 0; i < items.size(); i++) {
CompoundTag entry = items.getCompoundOrEmpty(i);
int slot = entry.getByteOr("Slot", (byte) 0) & 255;
if (slot < result.length) {
entry.getCompound("Item").flatMap(itemTag ->
ItemStack.CODEC.parse(server.registryAccess().createSerializationContext(NbtOps.INSTANCE), itemTag).result()
).ifPresent(stack -> result[slot] = stack);
}
}
} catch (Exception e) {
PotatocatSDuelMod.LOGGER.error("Failed to read kit " + kitName, e);
}
return result;
}
public static boolean loadKit(String kitName, ServerPlayer player) {
ItemStack[] items = readKitItems(kitName, player.getUUID(), player.level().getServer());
player.getInventory().clearContent();
for (int i = 0; i < items.length && i < player.getInventory().getContainerSize(); i++) {
player.getInventory().setItem(i, items[i].copy());
}
player.containerMenu.broadcastChanges();
return true;
}
public static List listKits() {
List kits = new ArrayList<>();
try (var stream = Files.list(dataDir.resolve("kits"))) {
stream.filter(p -> p.toString().endsWith(".nbt"))
.forEach(p -> kits.add(p.getFileName().toString().replace(".nbt", "")));
} catch (Exception ignored) {}
return kits;
}
public static String pasteArenaSchematic(ServerPlayer admin, String arenaName, String fileName) {
String cleanName = fileName.endsWith(".nbt") ? fileName : fileName + ".nbt";
Path schemPath = dataDir.resolve("schematics").resolve(cleanName);
if (!Files.exists(schemPath)) {
return "Schematic not found! Put " + cleanName + " inside world/pvpduel/schematics/";
}
try {
CompoundTag nbt = NbtIo.readCompressed(schemPath, NbtAccounter.unlimitedHeap());
ServerLevel level = (ServerLevel) admin.level();
StructureTemplate template = new StructureTemplate();
template.load(level.holderLookup(Registries.BLOCK), nbt);
BlockPos origin = admin.blockPosition();
template.placeInWorld(level, origin, origin, new StructurePlaceSettings(), level.getRandom(), Block.UPDATE_CLIENTS);
Vec3i size = template.getSize();
BlockPos maxCorner = origin.offset(Math.max(0, size.getX() - 1), Math.max(0, size.getY() - 1), Math.max(0, size.getZ() - 1));
ArenaData arena = ARENAS.computeIfAbsent(arenaName, k -> new ArenaData());
arena.bound1 = new BlockCoord(origin.getX(), origin.getY(), origin.getZ());
arena.bound2 = new BlockCoord(maxCorner.getX(), maxCorner.getY(), maxCorner.getZ());
String dim = level.dimension().identifier().toString();
for (int x = origin.getX(); x <= maxCorner.getX(); x++) {
for (int y = origin.getY(); y <= maxCorner.getY(); y++) {
for (int z = origin.getZ(); z <= maxCorner.getZ(); z++) {
BlockPos p = new BlockPos(x, y, z);
if (level.getBlockState(p).is(Blocks.REDSTONE_BLOCK)) {
arena.pos1 = new SpawnPos(dim, x + 0.5, y + 1.0, z + 0.5, 0f, 0f);
} else if (level.getBlockState(p).is(Blocks.LAPIS_BLOCK)) {
arena.pos2 = new SpawnPos(dim, x + 0.5, y + 1.0, z + 0.5, 180f, 0f);
}
}
}
}
save(level.getServer());
return "Pasted schematic " + cleanName + " and set arena " + arenaName + " bounds!";
} catch (Exception e) {
PotatocatSDuelMod.LOGGER.error("Failed to paste schematic", e);
return "Error pasting schematic: " + e.getMessage();
}
}
}

#### File 2: Save as `DuelManager.java`
```java
package deulmod.potato;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class DuelManager {
    public record PendingInvite(UUID challenger, String kit, boolean ranked, long expiresAt) {}

    public static class ActiveDuel {
        public final UUID p1;
        public final UUID p2;
        public final String arenaName;
        public final String kit;
        public final boolean ranked;
        public final MinecraftServer server;
        public final Map<BlockPos, BlockState> blockSnapshot;

        public ActiveDuel(UUID p1, UUID p2, String arenaName, String kit, boolean ranked, MinecraftServer server, Map<BlockPos, BlockState> blockSnapshot) {
            this.p1 = p1;
            this.p2 = p2;
            this.arenaName = arenaName;
            this.kit = kit;
            this.ranked = ranked;
            this.server = server;
            this.blockSnapshot = blockSnapshot;
        }

        public UUID opponentOf(UUID player) {
            return player.equals(p1) ? p2 : p1;
        }
    }

    private static final Map<UUID, PendingInvite> INVITES = new HashMap<>();
    private static final Map<UUID, ActiveDuel> ACTIVE_DUELS = new HashMap<>();
    private static final Map<String, UUID> QUEUES = new HashMap<>();
    private static MinecraftServer lastServer;

    public static MinecraftServer getServer() {
        return lastServer;
    }

    public static boolean isInDuel(UUID uuid) {
        return ACTIVE_DUELS.containsKey(uuid);
    }

    public static void sendInvite(ServerPlayer from, ServerPlayer to, String kit, boolean ranked) {
        lastServer = from.level().getServer();
        if (from.getUUID().equals(to.getUUID())) {
            from.sendSystemMessage(Component.literal("You cannot duel yourself."));
            return;
        }
        if (isInDuel(from.getUUID()) || isInDuel(to.getUUID())) {
            from.sendSystemMessage(Component.literal("One of you is already in a duel."));
            return;
        }
        INVITES.put(to.getUUID(), new PendingInvite(from.getUUID(), kit, ranked, System.currentTimeMillis() + 60_000));
        from.sendSystemMessage(Component.literal("Duel request sent to " + to.getName().getString() + " (Kit: " + kit + ")."));
        to.sendSystemMessage(Component.literal(from.getName().getString() + " challenged you to a duel with kit " + kit + "! Type /duel accept to fight."));
    }

    public static void acceptInvite(ServerPlayer target) {
        lastServer = target.level().getServer();
        PendingInvite invite = INVITES.remove(target.getUUID());
        if (invite == null || System.currentTimeMillis() > invite.expiresAt()) {
            target.sendSystemMessage(Component.literal("You have no active duel invites."));
            return;
        }
        ServerPlayer challenger = target.level().getServer().getPlayerList().getPlayer(invite.challenger());
        if (challenger == null || isInDuel(challenger.getUUID())) {
            target.sendSystemMessage(Component.literal("Challenger is no longer available."));
            return;
        }
        startDuel(challenger, target, invite.kit(), invite.ranked());
    }

    public static void joinQueue(ServerPlayer player, String kit, boolean ranked) {
        lastServer = player.level().getServer();
        if (isInDuel(player.getUUID())) {
            player.sendSystemMessage(Component.literal("You are already in a duel."));
            return;
        }
        leaveQueue(player.getUUID());
        String key = (ranked ? "ranked:" : "unranked:") + kit.toLowerCase();
        UUID waitingId = QUEUES.remove(key);

        if (waitingId != null && !waitingId.equals(player.getUUID())) {
            ServerPlayer opponent = player.level().getServer().getPlayerList().getPlayer(waitingId);
            if (opponent != null && !isInDuel(opponent.getUUID())) {
                startDuel(opponent, player, kit, ranked);
                return;
            }
        }
        QUEUES.put(key, player.getUUID());
        player.sendSystemMessage(Component.literal("Joined " + (ranked ? "Ranked" : "Unranked") + " queue for kit " + kit + "..."));
    }

    public static void leaveQueue(UUID uuid) {
        QUEUES.values().removeIf(id -> id.equals(uuid));
    }

    public static void startDuel(ServerPlayer p1, ServerPlayer p2, String kit, boolean ranked) {
        MinecraftServer server = p1.level().getServer();
        lastServer = server;
        String chosenArena = null;
        for (var entry : DuelStorage.ARENAS.entrySet()) {
            boolean inUse = ACTIVE_DUELS.values().stream().anyMatch(d -> d.arenaName.equals(entry.getKey()));
            if (!inUse && entry.getValue().pos1 != null && entry.getValue().pos2 != null) {
                chosenArena = entry.getKey();
                break;
            }
        }

        if (chosenArena == null) {
            p1.sendSystemMessage(Component.literal("No free arenas available! Ask an admin to set one with /duel admin."));
            p2.sendSystemMessage(Component.literal("No free arenas available!"));
            return;
        }

        DuelStorage.ArenaData arena = DuelStorage.ARENAS.get(chosenArena);
        Map<BlockPos, BlockState> snapshot = captureArenaSnapshot(server, arena);

        DuelStorage.saveInventoryBackup(p1);
        DuelStorage.saveInventoryBackup(p2);

        teleport(p1, arena.pos1);
        teleport(p2, arena.pos2);

        prepareFighter(p1, kit);
        prepareFighter(p2, kit);

        ActiveDuel duel = new ActiveDuel(p1.getUUID(), p2.getUUID(), chosenArena, kit, ranked, server, snapshot);
        ACTIVE_DUELS.put(p1.getUUID(), duel);
        ACTIVE_DUELS.put(p2.getUUID(), duel);

        String msg = "DUEL STARTED! " + p1.getName().getString() + " vs " + p2.getName().getString() + " (Kit: " + kit + ")";
        p1.sendSystemMessage(Component.literal(msg));
        p2.sendSystemMessage(Component.literal(msg));
    }

    public static void handleDuelLoss(ServerPlayer loser) {
        ActiveDuel duel = ACTIVE_DUELS.remove(loser.getUUID());
        if (duel == null) return;
        UUID winnerId = duel.opponentOf(loser.getUUID());
        ACTIVE_DUELS.remove(winnerId);

        ServerPlayer winner = duel.server.getPlayerList().getPlayer(winnerId);
        restorePlayerState(loser);
        if (winner != null) {
            restorePlayerState(winner);
        }

        DuelStorage.ArenaData arena = DuelStorage.ARENAS.get(duel.arenaName);
        if (arena != null) {
            restoreArenaSnapshot(duel.server, arena, duel.blockSnapshot);
        }

        String eloSuffix = "";
        if (duel.ranked) {
            int wElo = DuelStorage.getElo(winnerId);
            int lElo = DuelStorage.getElo(loser.getUUID());
            double expected = 1.0 / (1.0 + Math.pow(10.0, (lElo - wElo) / 400.0));
            int delta = Math.max(5, (int) Math.round(32 * (1.0 - expected)));
            DuelStorage.ELO.put(winnerId, wElo + delta);
            DuelStorage.ELO.put(loser.getUUID(), Math.max(100, lElo - delta));
            DuelStorage.save(duel.server);
            eloSuffix = " (+" + delta + " / -" + delta + " Elo)";
        }

        String winnerName = winner != null ? winner.getName().getString() : "Opponent";
        duel.server.getPlayerList().broadcastSystemMessage(
            Component.literal("[Duel] " + winnerName + " defeated " + loser.getName().getString() + eloSuffix),
            false
        );
    }

    public static void restorePlayerState(ServerPlayer player) {
        player.getInventory().clearContent();
        player.removeAllEffects();
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.setRemainingFireTicks(0);

        DuelStorage.SpawnPos returnPos = DuelStorage.restoreInventoryBackup(player);
        if (returnPos != null) {
            teleport(player, DuelStorage.LOBBY_SPAWN != null ? DuelStorage.LOBBY_SPAWN : returnPos);
        } else if (DuelStorage.LOBBY_SPAWN != null) {
            teleport(player, DuelStorage.LOBBY_SPAWN);
        }
        player.containerMenu.broadcastChanges();
    }

    private static Map<BlockPos, BlockState> captureArenaSnapshot(MinecraftServer server, DuelStorage.ArenaData arena) {
        Map<BlockPos, BlockState> snapshot = new HashMap<>();
        if (arena.bound1 == null || arena.bound2 == null || arena.pos1 == null) return snapshot;
        ServerLevel level = server.getLevel(arena.pos1.worldKey());
        if (level == null) return snapshot;

        int minX = Math.min(arena.bound1.x(), arena.bound2.x());
        int minY = Math.min(arena.bound1.y(), arena.bound2.y());
        int minZ = Math.min(arena.bound1.z(), arena.bound2.z());
        int maxX = Math.max(arena.bound1.x(), arena.bound2.x());
        int maxY = Math.max(arena.bound1.y(), arena.bound2.y());
        int maxZ = Math.max(arena.bound1.z(), arena.bound2.z());

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    snapshot.put(pos, level.getBlockState(pos));
                }
            }
        }
        return snapshot;
    }
private static void restoreArenaSnapshot(MinecraftServer server, DuelStorage.ArenaData arena, Map<BlockPos, BlockState> snapshot) {
if (arena.bound1 == null || arena.bound2 == null || arena.pos1 == null) return;
ServerLevel level = server.getLevel(arena.pos1.worldKey());
if (level == null) return;
for (var entry : snapshot.entrySet()) {
if (!level.getBlockState(entry.getKey()).equals(entry.getValue())) {
level.setBlock(entry.getKey(), entry.getValue(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
}
}
AABB box = new AABB(
Math.min(arena.bound1.x(), arena.bound2.x()) - 1,
Math.min(arena.bound1.y(), arena.bound2.y()) - 1,
Math.min(arena.bound1.z(), arena.bound2.z()) - 1,
Math.max(arena.bound1.x(), arena.bound2.x()) + 2,
Math.max(arena.bound1.y(), arena.bound2.y()) + 2,
Math.max(arena.bound1.z(), arena.bound2.z()) + 2
);
for (Entity entity : level.getEntities((Entity) null, box, e -> e instanceof ItemEntity || e instanceof EndCrystal || e instanceof Projectile)) {
entity.discard();
}
}
private static void prepareFighter(ServerPlayer player, String kit) {
player.setGameMode(GameType.SURVIVAL);
player.removeAllEffects();
player.setHealth(player.getMaxHealth());
player.getFoodData().setFoodLevel(20);
player.setRemainingFireTicks(0);
DuelStorage.loadKit(kit, player);
}
private static void teleport(ServerPlayer player, DuelStorage.SpawnPos pos) {
ServerLevel level = player.level().getServer().getLevel(pos.worldKey());
if (level != null) {
player.teleportTo(level, pos.x(), pos.y(), pos.z(), Set.of(), pos.yaw(), pos.pitch(), false);
}
}
}

### Step 2: Drag & Drop Both Files Into GitHub
1. On GitHub, click into **`src/main/java/deulmod/potato`** (so you see the list of `.java` files).
2. Click **Add file** -> **Upload files**.
3. Drag both **`DuelStorage.java`** and **`DuelManager.java`** from your Desktop into the upload box and click **Commit changes**—GitHub will overwrite the old versions cleanly.
4. Click the **Actions** tab to watch it build!

<FollowUp>
Once you upload those two files and check the **Actions** tab, let me know if it finishes with a **green checkmark** or paste any **compile error lines** if anything fails!
</FollowUp>

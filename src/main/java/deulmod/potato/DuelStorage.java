java
package deulmod.potato;

import com.google.gson.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.resources.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.levelgen.structure.templatesystem.*;
import net.minecraft.world.level.storage.LevelResource;
import java.nio.file.*;
import java.util.*;

public class DuelStorage {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public record SpawnPos(String dimension, double x, double y, double z, float yaw, float pitch) {
        public ResourceKey<Level> worldKey() { return ResourceKey.create(Registries.DIMENSION, Identifier.parse(dimension)); }
    }
    public record BlockCoord(int x, int y, int z) {}
    public static class ArenaData { public SpawnPos pos1, pos2; public BlockCoord bound1, bound2; }

    public static final Map<String, ArenaData> ARENAS = new HashMap<>();
    public static final Map<UUID, Integer> ELO = new HashMap<>();
    public static SpawnPos LOBBY_SPAWN = null;
    private static Path dataDir;

    public static void load(MinecraftServer server) {
        dataDir = server.getWorldPath(LevelResource.ROOT).resolve("pvpduel");
        try {
            for (String d : List.of("kits", "player_kits", "schematics", "backups")) Files.createDirectories(dataDir.resolve(d));
            Path f = dataDir.resolve("data.json");
            if (Files.exists(f)) {
                JsonObject r = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
                if (r.has("lobby")) LOBBY_SPAWN = GSON.fromJson(r.get("lobby"), SpawnPos.class);
                if (r.has("arenas")) r.getAsJsonObject("arenas").entrySet().forEach(e -> ARENAS.put(e.getKey(), GSON.fromJson(e.getValue(), ArenaData.class)));
                if (r.has("elo")) r.getAsJsonObject("elo").entrySet().forEach(e -> ELO.put(UUID.fromString(e.getKey()), e.getValue().getAsInt()));
            }
        } catch (Exception e) { PotatocatSDuelMod.LOGGER.error("Load failed", e); }
    }

    public static void save(MinecraftServer server) {
        if (dataDir == null) return;
        try {
            JsonObject r = new JsonObject();
            if (LOBBY_SPAWN != null) r.add("lobby", GSON.toJsonTree(LOBBY_SPAWN));
            JsonObject a = new JsonObject(); ARENAS.forEach((k, v) -> a.add(k, GSON.toJsonTree(v))); r.add("arenas", a);
            JsonObject el = new JsonObject(); ELO.forEach((u, v) -> el.addProperty(u.toString(), v)); r.add("elo", el);
            Files.writeString(dataDir.resolve("data.json"), GSON.toJson(r));
        } catch (Exception e) { PotatocatSDuelMod.LOGGER.error("Save failed", e); }
    }

    public static int getElo(UUID u) { return ELO.computeIfAbsent(u, k -> 1000); }
    public static boolean hasDiskBackup(UUID u) { return dataDir != null && Files.exists(dataDir.resolve("backups").resolve(u + ".nbt")); }

    public static void saveInventoryBackup(ServerPlayer p) {
        try {
            CompoundTag r = new CompoundTag(); ListTag list = new ListTag();
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                ItemStack s = p.getInventory().getItem(i);
                if (!s.isEmpty()) {
                    CompoundTag e = new CompoundTag(); e.putByte("Slot", (byte) i);
                    ItemStack.CODEC.encodeStart(p.registryAccess().createSerializationContext(NbtOps.INSTANCE), s).result().ifPresent(t -> e.put("Item", t));
                    list.add(e);
                }
            }
            r.put("Items", list); r.putString("GameMode", p.gameMode.getGameModeForPlayer().getName());
            r.putString("Dim", p.level().dimension().identifier().toString());
            r.putDouble("X", p.getX()); r.putDouble("Y", p.getY()); r.putDouble("Z", p.getZ());
            r.putFloat("Yaw", p.getYRot()); r.putFloat("Pitch", p.getXRot());
            NbtIo.writeCompressed(r, dataDir.resolve("backups").resolve(p.getUUID() + ".nbt"));
        } catch (Exception e) { PotatocatSDuelMod.LOGGER.error("Backup failed", e); }
    }

    public static SpawnPos restoreInventoryBackup(ServerPlayer p) {
        Path f = dataDir.resolve("backups").resolve(p.getUUID() + ".nbt");
        if (!Files.exists(f)) return null;
        try {
            CompoundTag r = NbtIo.readCompressed(f, NbtAccounter.unlimitedHeap());
            p.getInventory().clearContent();
            ListTag list = r.getListOrEmpty("Items");
            for (int i = 0; i < list.size(); i++) {
                CompoundTag e = list.getCompoundOrEmpty(i);
                int slot = e.getByteOr("Slot", (byte) 0) & 255;
                e.getCompound("Item").flatMap(t -> ItemStack.CODEC.parse(p.registryAccess().createSerializationContext(NbtOps.INSTANCE), t).result()).ifPresent(s -> p.getInventory().setItem(slot, s));
            }
            p.setGameMode(GameType.byName(r.getStringOr("GameMode", "survival"), GameType.SURVIVAL));
            p.containerMenu.broadcastChanges();
            SpawnPos pos = new SpawnPos(r.getStringOr("Dim", "minecraft:overworld"), r.getDoubleOr("X", p.getX()), r.getDoubleOr("Y", p.getY()), r.getDoubleOr("Z", p.getZ()), r.getFloatOr("Yaw", 0f), r.getFloatOr("Pitch", 0f));
            Files.deleteIfExists(f);
            return pos;
        } catch (Exception e) { return null; }
    }

    public static void saveKit(String name, ServerPlayer p) throws Exception {
        CompoundTag r = new CompoundTag(); ListTag list = new ListTag();
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (!s.isEmpty()) {
                CompoundTag e = new CompoundTag(); e.putByte("Slot", (byte) i);
                ItemStack.CODEC.encodeStart(p.registryAccess().createSerializationContext(NbtOps.INSTANCE), s).result().ifPresent(t -> e.put("Item", t));
                list.add(e);
            }
        }
        r.put("Items", list);
        NbtIo.writeCompressed(r, dataDir.resolve("kits").resolve(name.toLowerCase() + ".nbt"));
    }

    public static void savePlayerKitLayout(UUID u, String name, ItemStack[] slots) throws Exception {
        Path dir = dataDir.resolve("player_kits").resolve(u.toString()); Files.createDirectories(dir);
        MinecraftServer srv = DuelManager.getServer(); if (srv == null) return;
        CompoundTag r = new CompoundTag(); ListTag list = new ListTag();
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != null && !slots[i].isEmpty()) {
                CompoundTag e = new CompoundTag(); e.putByte("Slot", (byte) i);
                ItemStack.CODEC.encodeStart(srv.registryAccess().createSerializationContext(NbtOps.INSTANCE), slots[i]).result().ifPresent(t -> e.put("Item", t));
                list.add(e);
            }
        }
        r.put("Items", list);
        NbtIo.writeCompressed(r, dir.resolve(name.toLowerCase() + ".nbt"));
    }

    public static void deletePlayerKitLayout(UUID u, String name) {
        try { Files.deleteIfExists(dataDir.resolve("player_kits").resolve(u.toString()).resolve(name.toLowerCase() + ".nbt")); } catch (Exception ignored) {}
    }

    public static boolean loadKit(String name, ServerPlayer p) {
        Path custom = dataDir.resolve("player_kits").resolve(p.getUUID().toString()).resolve(name.toLowerCase() + ".nbt");
        Path chosen = Files.exists(custom) ? custom : dataDir.resolve("kits").resolve(name.toLowerCase() + ".nbt");
        if (!Files.exists(chosen)) return false;
        try {
            CompoundTag r = NbtIo.readCompressed(chosen, NbtAccounter.unlimitedHeap());
            p.getInventory().clearContent();
            ListTag list = r.getListOrEmpty("Items");
            for (int i = 0; i < list.size(); i++) {
                CompoundTag e = list.getCompoundOrEmpty(i);
                int slot = e.getByteOr("Slot", (byte) 0) & 255;
                e.getCompound("Item").flatMap(t -> ItemStack.CODEC.parse(p.registryAccess().createSerializationContext(NbtOps.INSTANCE), t).result()).ifPresent(s -> p.getInventory().setItem(slot, s));
            }
            p.containerMenu.broadcastChanges();
            return true;
        } catch (Exception e) { return false; }
    }

    public static List<String> listKits() {
        List<String> kits = new ArrayList<>();
        try (var s = Files.list(dataDir.resolve("kits"))) { s.filter(p -> p.toString().endsWith(".nbt")).forEach(p -> kits.add(p.getFileName().toString().replace(".nbt", ""))); } catch (Exception ignored) {}
        return kits;
    }

    public static String pasteArenaSchematic(ServerPlayer admin, String arenaName, String fileName) {
        String clean = fileName.endsWith(".nbt") ? fileName : fileName + ".nbt";
        Path path = dataDir.resolve("schematics").resolve(clean);
        if (!Files.exists(path)) return "Schematic not found in world/pvpduel/schematics/" + clean;
        try {
            CompoundTag nbt = NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
            ServerLevel lvl = (ServerLevel) admin.level();
            StructureTemplate tpl = new StructureTemplate();
            tpl.load(lvl.holderLookup(Registries.BLOCK), nbt);
            BlockPos orig = admin.blockPosition();
            tpl.placeInWorld(lvl, orig, orig, new StructurePlaceSettings(), lvl.getRandom(), Block.UPDATE_CLIENTS);
            Vec3i sz = tpl.getSize();
            BlockPos max = orig.offset(Math.max(0, sz.getX() - 1), Math.max(0, sz.getY() - 1), Math.max(0, sz.getZ() - 1));
            ArenaData a = ARENAS.computeIfAbsent(arenaName, k -> new ArenaData());
            a.bound1 = new BlockCoord(orig.getX(), orig.getY(), orig.getZ());
Use code with caution.
a.bound2 = new BlockCoord(max.getX(), max.getY(), max.getZ());
String dim = lvl.dimension().identifier().toString();
for (int x = orig.getX(); x <= max.getX(); x++)
for (int y = orig.getY(); y <= max.getY(); y++)
for (int z = orig.getZ(); z <= max.getZ(); z++) {
BlockPos bp = new BlockPos(x, y, z);
if (lvl.getBlockState(bp).is(Blocks.REDSTONE_BLOCK)) a.pos1 = new SpawnPos(dim, x + 0.5, y + 1.0, z + 0.5, 0f, 0f);
else if (lvl.getBlockState(bp).is(Blocks.LAPIS_BLOCK)) a.pos2 = new SpawnPos(dim, x + 0.5, y + 1.0, z + 0.5, 180f, 0f);
}
save(lvl.getServer());
return "Pasted " + clean + " and configured arena " + arenaName + "!";
} catch (Exception e) { return "Error: " + e.getMessage(); }
}
}

3. **Now open `src/main/java/deulmod/potato/DuelManager.java` on GitHub** -> click **Edit (Pencil)** -> press **`Ctrl + A`** -> **Delete** -> paste this compact `DuelManager.java` -> click **Commit changes** twice:

```java
package deulmod.potato;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import java.util.*;

public class DuelManager {
    public record PendingInvite(UUID challenger, String kit, boolean ranked, long expiresAt) {}
    public static class ActiveDuel {
        public final UUID p1, p2; public final String arenaName, kit; public final boolean ranked;
        public final MinecraftServer server; public final Map<BlockPos, BlockState> snap;
        public ActiveDuel(UUID p1, UUID p2, String a, String k, boolean r, MinecraftServer s, Map<BlockPos, BlockState> sn) {
            this.p1 = p1; this.p2 = p2; arenaName = a; kit = k; ranked = r; server = s; snap = sn;
        }
        public UUID opponentOf(UUID u) { return u.equals(p1) ? p2 : p1; }
    }

    private static final Map<UUID, PendingInvite> INVITES = new HashMap<>();
    private static final Map<UUID, ActiveDuel> ACTIVE = new HashMap<>();
    private static final Map<String, UUID> QUEUES = new HashMap<>();
    private static MinecraftServer lastServer;

    public static MinecraftServer getServer() { return lastServer; }
    public static boolean isInDuel(UUID u) { return ACTIVE.containsKey(u); }

    public static void sendInvite(ServerPlayer from, ServerPlayer to, String kit, boolean ranked) {
        lastServer = from.level().getServer();
        if (from.getUUID().equals(to.getUUID()) || isInDuel(from.getUUID()) || isInDuel(to.getUUID())) {
            from.sendSystemMessage(Component.literal("Cannot send duel invite right now.")); return;
        }
        INVITES.put(to.getUUID(), new PendingInvite(from.getUUID(), kit, ranked, System.currentTimeMillis() + 60_000));
        from.sendSystemMessage(Component.literal("Duel request sent to " + to.getName().getString() + " (" + kit + ")."));
        to.sendSystemMessage(Component.literal(from.getName().getString() + " challenged you (" + kit + ")! Type /duel accept."));
    }

    public static void acceptInvite(ServerPlayer target) {
        lastServer = target.level().getServer();
        PendingInvite inv = INVITES.remove(target.getUUID());
        if (inv == null || System.currentTimeMillis() > inv.expiresAt()) {
            target.sendSystemMessage(Component.literal("No active duel invite.")); return;
        }
        ServerPlayer ch = target.level().getServer().getPlayerList().getPlayer(inv.challenger());
        if (ch == null || isInDuel(ch.getUUID())) { target.sendSystemMessage(Component.literal("Challenger unavailable.")); return; }
        startDuel(ch, target, inv.kit(), inv.ranked());
    }

    public static void joinQueue(ServerPlayer p, String kit, boolean ranked) {
        lastServer = p.level().getServer();
        if (isInDuel(p.getUUID())) { p.sendSystemMessage(Component.literal("Already in a duel.")); return; }
        leaveQueue(p.getUUID());
        String key = (ranked ? "r:" : "u:") + kit.toLowerCase();
        UUID wait = QUEUES.remove(key);
        if (wait != null && !wait.equals(p.getUUID())) {
            ServerPlayer opp = p.level().getServer().getPlayerList().getPlayer(wait);
            if (opp != null && !isInDuel(opp.getUUID())) { startDuel(opp, p, kit, ranked); return; }
        }
        QUEUES.put(key, p.getUUID());
        p.sendSystemMessage(Component.literal("Joined queue for " + kit + "..."));
    }

    public static void leaveQueue(UUID u) { QUEUES.values().removeIf(id -> id.equals(u)); }

    public static void startDuel(ServerPlayer p1, ServerPlayer p2, String kit, boolean ranked) {
        MinecraftServer srv = p1.level().getServer(); lastServer = srv;
        String chosen = null;
        for (var e : DuelStorage.ARENAS.entrySet()) {
            boolean used = ACTIVE.values().stream().anyMatch(d -> d.arenaName.equals(e.getKey()));
            if (!used && e.getValue().pos1 != null && e.getValue().pos2 != null) { chosen = e.getKey(); break; }
        }
        if (chosen == null) { p1.sendSystemMessage(Component.literal("No free arenas!")); return; }

        DuelStorage.ArenaData arena = DuelStorage.ARENAS.get(chosen);
        Map<BlockPos, BlockState> snap = capture(srv, arena);
        DuelStorage.saveInventoryBackup(p1); DuelStorage.saveInventoryBackup(p2);
        tp(p1, arena.pos1); tp(p2, arena.pos2);
        prep(p1, kit); prep(p2, kit);

        ActiveDuel d = new ActiveDuel(p1.getUUID(), p2.getUUID(), chosen, kit, ranked, srv, snap);
        ACTIVE.put(p1.getUUID(), d); ACTIVE.put(p2.getUUID(), d);
        String msg = "DUEL STARTED: " + p1.getName().getString() + " vs " + p2.getName().getString() + " (" + kit + ")";
        p1.sendSystemMessage(Component.literal(msg)); p2.sendSystemMessage(Component.literal(msg));
    }

    public static void handleDuelLoss(ServerPlayer loser) {
        ActiveDuel d = ACTIVE.remove(loser.getUUID()); if (d == null) return;
        UUID winId = d.opponentOf(loser.getUUID()); ACTIVE.remove(winId);
        ServerPlayer win = d.server.getPlayerList().getPlayer(winId);
        restorePlayerState(loser); if (win != null) restorePlayerState(win);
        DuelStorage.ArenaData a = DuelStorage.ARENAS.get(d.arenaName);
        if (a != null) restoreBlocks(d.server, a, d.snap);

        String eloStr = "";
        if (d.ranked) {
            int wE = DuelStorage.getElo(winId), lE = DuelStorage.getElo(loser.getUUID());
            int delta = Math.max(5, (int) Math.round(32 * (1.0 - (1.0 / (1.0 + Math.pow(10.0, (lE - wE) / 400.0))))));
            DuelStorage.ELO.put(winId, wE + delta); DuelStorage.ELO.put(loser.getUUID(), Math.max(100, lE - delta));
            DuelStorage.save(d.server); eloStr = " (+" + delta + " / -" + delta + " Elo)";
        }
        String wName = win != null ? win.getName().getString() : "Opponent";
        d.server.getPlayerList().broadcastSystemMessage(Component.literal("[Duel] " + wName + " defeated " + loser.getName().getString() + eloStr), false);
    }

    public static void restorePlayerState(ServerPlayer p) {
        p.getInventory().clearContent(); p.removeAllEffects();
        p.setHealth(p.getMaxHealth()); p.getFoodData().setFoodLevel(20); p.setRemainingFireTicks(0);
        DuelStorage.SpawnPos ret = DuelStorage.restoreInventoryBackup(p);
        if (ret != null) tp(p, DuelStorage.LOBBY_SPAWN != null ? DuelStorage.LOBBY_SPAWN : ret);
        else if (DuelStorage.LOBBY_SPAWN != null) tp(p, DuelStorage.LOBBY_SPAWN);
        p.containerMenu.broadcastChanges();
    }

    private static Map<BlockPos, BlockState> capture(MinecraftServer srv, DuelStorage.ArenaData a) {
        Map<BlockPos, BlockState> map = new HashMap<>();
        if (a.bound1 == null || a.bound2 == null || a.pos1 == null) return map;
        ServerLevel lvl = srv.getLevel(a.pos1.worldKey()); if (lvl == null) return map;
        for (int x = Math.min(a.bound1.x(), a.bound2.x()); x <= Math.max(a.bound1.x(), a.bound2.x()); x++)
            for (int y = Math.min(a.bound1.y(), a.bound2.y()); y <= Math.max(a.bound1.y(), a.bound2.y()); y++)
                for (int z = Math.min(a.bound1.z(), a.bound2.z()); z <= Math.max(a.bound1.z(), a.bound2.z()); z++) {
                    BlockPos bp = new BlockPos(x, y, z); map.put(bp, lvl.getBlockState(bp));
                }
        return map;
    }

    private static void restoreBlocks(MinecraftServer srv, DuelStorage.ArenaData a, Map<BlockPos, BlockState> map) {
        if (a.bound1 == null || a.bound2 == null || a.pos1 == null) return;
        ServerLevel lvl = srv.getLevel(a.pos1.worldKey()); if (lvl == null) return;
        map.forEach((bp, st) -> { if (!lvl.getBlockState(bp).equals(st)) lvl.setBlock(bp, st, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE); });
        AABB box = new AABB(Math.min(a.bound1.x(), a.bound2.x()) - 1, Math.min(a.bound1.y(), a.bound2.y()) - 1, Math.min(a.bound1.z(), a.bound2.z()) - 1,
            Math.max(a.bound1.x(), a.bound2.x()) + 2, Math.max(a.bound1.y(), a.bound2.y()) + 2, Math.max(a.bound1.z(), a.bound2.z()) + 2);
        for (Entity e : lvl.getEntities((Entity) null, box, ent -> ent instanceof ItemEntity || ent instanceof EndCrystal || ent instanceof Projectile)) e.discard();
    }

    private static void prep(ServerPlayer p, String kit) {
        p.setGameMode(GameType.SURVIVAL); p.removeAllEffects();
        p.setHealth(p.getMaxHealth()); p.getFoodData().setFoodLevel(20); p.setRemainingFireTicks(0);
        DuelStorage.loadKit(kit, p);
    }

    private static void tp(ServerPlayer p, DuelStorage.SpawnPos pos) {
        ServerLevel lvl = p.level().getServer().getLevel(pos.worldKey());
        if (lvl != null) p.teleportTo(lvl, pos.x(), pos.y(), pos.z(), Set.of(), pos.yaw(), pos.pitch(), false);
    }
}

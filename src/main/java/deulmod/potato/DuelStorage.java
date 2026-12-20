package deulmod.potato;

import com.google.gson.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.*;
import java.util.*;

public class DuelStorage {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public record SpawnPos(String dimension, double x, double y, double z, float yaw, float pitch) {
        public ResourceKey<Level> worldKey() {
            return ResourceKey.create(Registries.DIMENSION, Identifier.parse(dimension));
        }
    }

    public static class ArenaData {
        public SpawnPos pos1;
        public SpawnPos pos2;
    }

    public static final Map<String, ArenaData> ARENAS = new HashMap<>();
    public static final Map<UUID, Integer> ELO = new HashMap<>();
    public static SpawnPos LOBBY_SPAWN = null;
    private static Path dataDir;

    public static void load(MinecraftServer server) {
        dataDir = server.getWorldPath(LevelResource.ROOT).resolve("pvpduel");
        try {
            Files.createDirectories(dataDir.resolve("kits"));
            Path stateFile = dataDir.resolve("data.json");
            if (Files.exists(stateFile)) {
                JsonObject root = JsonParser.parseString(Files.readString(stateFile)).getAsJsonObject();
                if (root.has("lobby")) {
                    LOBBY_SPAWN = GSON.fromJson(root.get("lobby"), SpawnPos.class);
                }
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
            if (LOBBY_SPAWN != null) {
                root.add("lobby", GSON.toJsonTree(LOBBY_SPAWN));
            }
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

    public static boolean loadKit(String kitName, ServerPlayer player) {
        Path kitFile = dataDir.resolve("kits").resolve(kitName.toLowerCase() + ".nbt");
        if (!Files.exists(kitFile)) return false;
        try {
            CompoundTag root = NbtIo.readCompressed(kitFile, NbtAccounter.unlimitedHeap());
            player.getInventory().clearContent();
            ListTag items = root.getListOrEmpty("Items");
            for (int i = 0; i < items.size(); i++) {
                CompoundTag entry = items.getCompoundOrEmpty(i);
                int slot = entry.getByteOr("Slot", (byte) 0) & 255;
                entry.getCompound("Item").flatMap(itemTag ->
                    ItemStack.CODEC.parse(player.registryAccess().createSerializationContext(NbtOps.INSTANCE), itemTag).result()
                ).ifPresent(stack -> player.getInventory().setItem(slot, stack));
            }
            player.containerMenu.broadcastChanges();
            return true;
        } catch (Exception e) {
            PotatocatSDuelMod.LOGGER.error("Failed to load kit " + kitName, e);
            return false;
        }
    }

    public static List<String> listKits() {
        List<String> kits = new ArrayList<>();
        try (var stream = Files.list(dataDir.resolve("kits"))) {
            stream.filter(p -> p.toString().endsWith(".nbt"))
                  .forEach(p -> kits.add(p.getFileName().toString().replace(".nbt", "")));
        } catch (Exception ignored) {}
        return kits;
    }
}

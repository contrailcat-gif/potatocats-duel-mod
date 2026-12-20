package deulmod.potato;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import java.util.*;

public class DuelManager {
    public record PendingInvite(UUID challenger, String kit, boolean ranked, long expiresAt) {}
    public record SavedState(ItemStack[] inventory, DuelStorage.SpawnPos returnPos, GameType gameMode) {}

    public static class ActiveDuel {
        public final UUID p1;
        public final UUID p2;
        public final String arenaName;
        public final String kit;
        public final boolean ranked;
        public final MinecraftServer server;

        public ActiveDuel(UUID p1, UUID p2, String arenaName, String kit, boolean ranked, MinecraftServer server) {
            this.p1 = p1;
            this.p2 = p2;
            this.arenaName = arenaName;
            this.kit = kit;
            this.ranked = ranked;
            this.server = server;
        }

        public UUID opponentOf(UUID player) {
            return player.equals(p1) ? p2 : p1;
        }
    }

    private static final Map<UUID, PendingInvite> INVITES = new HashMap<>();
    private static final Map<UUID, ActiveDuel> ACTIVE_DUELS = new HashMap<>();
    private static final Map<UUID, SavedState> SAVED_STATES = new HashMap<>();
    private static final Map<String, UUID> QUEUES = new HashMap<>();

    public static boolean isInDuel(UUID uuid) {
        return ACTIVE_DUELS.containsKey(uuid);
    }

    public static void sendInvite(ServerPlayer from, ServerPlayer to, String kit, boolean ranked) {
        if (from.getUUID().equals(to.getUUID())) {
            from.sendSystemMessage(Component.literal("§cYou cannot duel yourself."));
            return;
        }
        if (isInDuel(from.getUUID()) || isInDuel(to.getUUID())) {
            from.sendSystemMessage(Component.literal("§cOne of you is already in a duel."));
            return;
        }
        INVITES.put(to.getUUID(), new PendingInvite(from.getUUID(), kit, ranked, System.currentTimeMillis() + 60_000));
        from.sendSystemMessage(Component.literal("§aDuel request sent to §e" + to.getName().getString() + " §a(Kit: §b" + kit + "§a)."));
        to.sendSystemMessage(Component.literal("§e" + from.getName().getString() + " §achallenged you to a " +
            (ranked ? "§6Ranked" : "§7Unranked") + " §aduel with kit §b" + kit + "§a! Type §e/duel accept §ato fight."));
    }

    public static void acceptInvite(ServerPlayer target) {
        PendingInvite invite = INVITES.remove(target.getUUID());
        if (invite == null || System.currentTimeMillis() > invite.expiresAt()) {
            target.sendSystemMessage(Component.literal("§cYou have no active duel invites."));
            return;
        }
        ServerPlayer challenger = target.level().getServer().getPlayerList().getPlayer(invite.challenger());
        if (challenger == null || isInDuel(challenger.getUUID())) {
            target.sendSystemMessage(Component.literal("§cChallenger is no longer available."));
            return;
        }
        startDuel(challenger, target, invite.kit(), invite.ranked());
    }

    public static void joinQueue(ServerPlayer player, String kit, boolean ranked) {
        if (isInDuel(player.getUUID())) {
            player.sendSystemMessage(Component.literal("§cYou are already in a duel."));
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
        player.sendSystemMessage(Component.literal("§aJoined " + (ranked ? "§6Ranked" : "§7Unranked") + " §aqueue for kit §b" + kit + "§a..."));
    }

    public static void leaveQueue(UUID uuid) {
        QUEUES.values().removeIf(id -> id.equals(uuid));
    }

    public static void startDuel(ServerPlayer p1, ServerPlayer p2, String kit, boolean ranked) {
        MinecraftServer server = p1.level().getServer();
        String chosenArena = null;
        for (var entry : DuelStorage.ARENAS.entrySet()) {
            boolean inUse = ACTIVE_DUELS.values().stream().anyMatch(d -> d.arenaName.equals(entry.getKey()));
            if (!inUse && entry.getValue().pos1 != null && entry.getValue().pos2 != null) {
                chosenArena = entry.getKey();
                break;
            }
        }

        if (chosenArena == null) {
            p1.sendSystemMessage(Component.literal("§cNo free arenas available! Ask an admin to set one with /duel admin."));
            p2.sendSystemMessage(Component.literal("§cNo free arenas available!"));
            return;
        }

        savePlayerState(p1);
        savePlayerState(p2);

        DuelStorage.ArenaData arena = DuelStorage.ARENAS.get(chosenArena);
        teleport(p1, arena.pos1);
        teleport(p2, arena.pos2);

        prepareFighter(p1, kit);
        prepareFighter(p2, kit);

        ActiveDuel duel = new ActiveDuel(p1.getUUID(), p2.getUUID(), chosenArena, kit, ranked, server);
        ACTIVE_DUELS.put(p1.getUUID(), duel);
        ACTIVE_DUELS.put(p2.getUUID(), duel);

        String msg = "§6§lDUEL STARTED! §e" + p1.getName().getString() + " §7vs §e" + p2.getName().getString() + " §8(Kit: " + kit + ")";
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

        String eloSuffix = "";
        if (duel.ranked) {
            int wElo = DuelStorage.getElo(winnerId);
            int lElo = DuelStorage.getElo(loser.getUUID());
            double expected = 1.0 / (1.0 + Math.pow(10.0, (lElo - wElo) / 400.0));
            int delta = Math.max(5, (int) Math.round(32 * (1.0 - expected)));
            DuelStorage.ELO.put(winnerId, wElo + delta);
            DuelStorage.ELO.put(loser.getUUID(), Math.max(100, lElo - delta));
            DuelStorage.save(duel.server);
            eloSuffix = " §8(§a+" + delta + " §7/ §c-" + delta + " Elo§8)";
        }

        String winnerName = winner != null ? winner.getName().getString() : "Opponent";
        duel.server.getPlayerList().broadcastSystemMessage(
            Component.literal("§6[Duel] §e" + winnerName + " §adefeated §e" + loser.getName().getString() + eloSuffix),
            false
        );
    }

    private static void savePlayerState(ServerPlayer player) {
        ItemStack[] inv = new ItemStack[player.getInventory().getContainerSize()];
        for (int i = 0; i < inv.length; i++) {
            inv[i] = player.getInventory().getItem(i).copy();
        }
        DuelStorage.SpawnPos pos = new DuelStorage.SpawnPos(
            player.level().dimension().identifier().toString(),
            player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()
        );
        SAVED_STATES.put(player.getUUID(), new SavedState(inv, pos, player.gameMode.getGameModeForPlayer()));
    }

    private static void restorePlayerState(ServerPlayer player) {
        SavedState state = SAVED_STATES.remove(player.getUUID());
        player.getInventory().clearContent();
        player.removeAllEffects();
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.setRemainingFireTicks(0);

        if (state != null) {
            for (int i = 0; i < state.inventory().length; i++) {
                player.getInventory().setItem(i, state.inventory()[i]);
            }
            player.setGameMode(state.gameMode());
            teleport(player, DuelStorage.LOBBY_SPAWN != null ? DuelStorage.LOBBY_SPAWN : state.returnPos());
        }
        player.containerMenu.broadcastChanges();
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

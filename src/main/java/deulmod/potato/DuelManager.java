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

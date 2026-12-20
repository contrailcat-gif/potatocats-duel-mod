java
package deulmod.potato;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

public class DuelCommands {
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("duel")
            .executes(ctx -> {
                DuelGui.openMainMenu(ctx.getSource().getPlayerOrException());
                return 1;
            })
            .then(Commands.literal("gui")
                .executes(ctx -> {
                    DuelGui.openMainMenu(ctx.getSource().getPlayerOrException());
                    return 1;
                })
            )
            .then(Commands.literal("kitedit")
                .then(Commands.argument("kit", StringArgumentType.word())
                    .executes(ctx -> {
                        DuelGui.openKitEditor(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "kit"));
                        return 1;
                    })
                )
            )
            .then(Commands.argument("target", EntityArgument.player())
                .executes(ctx -> {
                    ServerPlayer sender = ctx.getSource().getPlayerOrException();
                    ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                    String defaultKit = DuelStorage.listKits().stream().findFirst().orElse("default");
                    DuelManager.sendInvite(sender, target, defaultKit, false);
                    return 1;
                })
                .then(Commands.argument("kit", StringArgumentType.word())
                    .executes(ctx -> {
                        ServerPlayer sender = ctx.getSource().getPlayerOrException();
                        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                        String kit = StringArgumentType.getString(ctx, "kit");
                        DuelManager.sendInvite(sender, target, kit, false);
                        return 1;
                    })
                )
            )
            .then(Commands.literal("accept")
                .executes(ctx -> {
                    DuelManager.acceptInvite(ctx.getSource().getPlayerOrException());
                    return 1;
                })
            )
            .then(Commands.literal("queue")
                .then(Commands.literal("ranked")
                    .then(Commands.argument("kit", StringArgumentType.word())
                        .executes(ctx -> {
                            DuelManager.joinQueue(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "kit"), true);
                            return 1;
                        })
                    )
                )
                .then(Commands.literal("unranked")
                    .then(Commands.argument("kit", StringArgumentType.word())
                        .executes(ctx -> {
                            DuelManager.joinQueue(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "kit"), false);
                            return 1;
                        })
                    )
                )
                .then(Commands.literal("leave")
                    .executes(ctx -> {
                        ServerPlayer p = ctx.getSource().getPlayerOrException();
                        DuelManager.leaveQueue(p.getUUID());
                        p.sendSystemMessage(Component.literal("§eLeft matchmaking queue."));
                        return 1;
                    })
                )
            )
            .then(Commands.literal("elo")
                .executes(ctx -> {
                    ServerPlayer p = ctx.getSource().getPlayerOrException();
                    p.sendSystemMessage(Component.literal("§6Your Elo: §e" + DuelStorage.getElo(p.getUUID())));
                    return 1;
                })
            )
            .then(Commands.literal("top")
                .executes(ctx -> {
                    var sorted = DuelStorage.ELO.entrySet().stream()
                        .sorted(Map.Entry.<UUID, Integer>comparingByValue().reversed())
                        .limit(10)
                        .toList();
                    ctx.getSource().sendSuccess(() -> Component.literal("§6§l--- Top Duelists (Elo) ---"), false);
                    int rank = 1;
                    for (var entry : sorted) {
                        var profile = ctx.getSource().getServer().getProfileCache().get(entry.getKey());
                        String name = profile.map(p -> p.getName()).orElse(entry.getKey().toString().substring(0, 8));
                        int r = rank++;
                        ctx.getSource().sendSuccess(() -> Component.literal("§e#" + r + " §f" + name + " §7- §a" + entry.getValue()), false);
                    }
                    return 1;
                })
            )
            .then(Commands.literal("kits")
                .executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.literal("§6Available Kits: §b" + String.join(", ", DuelStorage.listKits())), false);
                    return 1;
                })
            )
            .then(Commands.literal("admin")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("savekit")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            String name = StringArgumentType.getString(ctx, "name");
                            try {
                                DuelStorage.saveKit(name, p);
                                p.sendSystemMessage(Component.literal("§aSaved your current inventory & armor as kit §b" + name + "§a."));
                            } catch (Exception e) {
                                p.sendSystemMessage(Component.literal("§cFailed to save kit: " + e.getMessage()));
                            }
                            return 1;
                        })
                    )
                )
                .then(Commands.literal("pastearena")
                    .then(Commands.argument("arenaName", StringArgumentType.word())
                        .then(Commands.argument("schematicFile", StringArgumentType.word())
                            .executes(ctx -> {
                                ServerPlayer p = ctx.getSource().getPlayerOrException();
                                String arenaName = StringArgumentType.getString(ctx, "arenaName");
                                String file = StringArgumentType.getString(ctx, "schematicFile");
                                p.sendSystemMessage(Component.literal(DuelStorage.pasteArenaSchematic(p, arenaName, file)));
                                return 1;
                            })
                        )
                    )
                )
                .then(Commands.literal("setarena")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("spawn", IntegerArgumentType.integer(1, 2))
                            .executes(ctx -> {
                                ServerPlayer p = ctx.getSource().getPlayerOrException();
                                String name = StringArgumentType.getString(ctx, "name");
                                int spawn = IntegerArgumentType.getInteger(ctx, "spawn");
                                DuelStorage.ArenaData arena = DuelStorage.ARENAS.computeIfAbsent(name, k -> new DuelStorage.ArenaData());
                                DuelStorage.SpawnPos pos = new DuelStorage.SpawnPos(
                                    p.level().dimension().identifier().toString(),
                                    p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot()
                                );
                                if (spawn == 1) arena.pos1 = pos;
                                else arena.pos2 = pos;
                                DuelStorage.save(p.level().getServer());
                                p.sendSystemMessage(Component.literal("§aSet spawn #" + spawn + " for arena §e" + name + "§a."));
                                return 1;
                            })
                        )
                    )
                )
                .then(Commands.literal("setbound")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("corner", IntegerArgumentType.integer(1, 2))
                            .executes(ctx -> {
                                ServerPlayer p = ctx.getSource().getPlayerOrException();
                                String name = StringArgumentType.getString(ctx, "name");
                                int corner = IntegerArgumentType.getInteger(ctx, "corner");
                                DuelStorage.ArenaData arena = DuelStorage.ARENAS.computeIfAbsent(name, k -> new DuelStorage.ArenaData());
                                DuelStorage.BlockCoord coord = new DuelStorage.BlockCoord(p.getBlockX(), p.getBlockY(), p.getBlockZ());
                                if (corner == 1) arena.bound1 = coord;
                                else arena.bound2 = coord;
                                DuelStorage.save(p.level().getServer());
Use code with caution.
p.sendSystemMessage(Component.literal("§aSet arena §e" + name + " §abound corner #" + corner + " at §b" + coord.x() + ", " + coord.y() + ", " + coord.z()));
return 1;
})
)
)
)
.then(Commands.literal("setlobby")
.executes(ctx -> {
ServerPlayer p = ctx.getSource().getPlayerOrException();
DuelStorage.LOBBY_SPAWN = new DuelStorage.SpawnPos(
p.level().dimension().identifier().toString(),
p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot()
);
DuelStorage.save(p.level().getServer());
p.sendSystemMessage(Component.literal("§aSet duel return lobby spawn."));
return 1;
})
)
)
);
}
}

---

### How to Use the New Features In-Game
1. **Paste an Arena Schematic:**
   * Save your arena using a Minecraft **Structure Block** (or WorldEdit `.nbt` export)—optionally place one **Redstone Block** where Player 1 spawns and one **Lapis Block** where Player 2 spawns.
   * Upload that `.nbt` file into `world/pvpduel/schematics/` on PebbleHost (e.g., `crystal_arena.nbt`).
   * Stand where you want the corner of the arena pasted and run `/duel admin pastearena arena1 crystal_arena`.
2. **Open the Duel GUI & Kit Editor:**
   * Run `/duel` (or `/duel gui`) to open the clickable chest menu to queue **Ranked**, **Unranked**, or click the **Anvil** to arrange your personal kit layout and save it!

<FollowUp>
Once you commit those files on GitHub, check the **Actions** tab and let me know if it builds with a **green checkmark** or if any line needs a quick adjustment!
</FollowUp>

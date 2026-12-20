package deulmod.potato;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PotatocatSDuelMod implements ModInitializer {
    public static final String MOD_ID = "potatocats-duel-mod";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            DuelStorage.load(server);
            LOGGER.info("Potatocat's Duel Mod loaded with GUIs, Kit Editor & Schematic Arenas!");
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(DuelStorage::save);

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            DuelCommands.register(dispatcher);
        });

        // Restore player inventory on join if a previous session crashed mid-duel
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.getPlayer();
            if (DuelStorage.hasDiskBackup(player.getUUID())) {
                DuelManager.restorePlayerState(player);
            }
        });

        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayer victim && DuelManager.isInDuel(victim.getUUID())) {
                if (victim.getHealth() - amount <= 0.0f) {
                    DuelManager.handleDuelLoss(victim);
                    return false;
                }
            }
            return true;
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ServerPlayer player = handler.getPlayer();
            DuelManager.leaveQueue(player.getUUID());
            if (DuelManager.isInDuel(player.getUUID())) {
                DuelManager.handleDuelLoss(player);
            }
        });
    }
}



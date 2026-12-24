package com.example.velocityglobalchat;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles the CrossChat plugin channels and remembers which backend connections
 * have the companion plugin, as shown by the metadata it publishes.
 */
public class CompanionTracker {

    static final MinecraftChannelIdentifier METADATA_CHANNEL =
            MinecraftChannelIdentifier.from("crosschat:metadata");

    private final Map<UUID, ServerConnection> companions = new ConcurrentHashMap<>();
    private final LuckPermsHook luckPerms;
    private final Logger logger;

    public CompanionTracker(LuckPermsHook luckPerms, Logger logger) {
        this.luckPerms = luckPerms;
        this.logger = logger;
    }

    boolean isActive(UUID playerId, ServerConnection connection) {
        return companions.get(playerId) == connection;
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        boolean metadata = METADATA_CHANNEL.equals(event.getIdentifier());
        if (!metadata && !GlobalChatListener.SUPPRESS_CHANNEL.equals(event.getIdentifier())) return;

        // These channels are internal: never relay them between clients and backends.
        event.setResult(PluginMessageEvent.ForwardResult.handled());

        // Clients can send on any channel, so only a backend server is trusted.
        if (!metadata || !(event.getSource() instanceof ServerConnection connection)) return;

        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(event.getData()));
            UUID playerId = new UUID(input.readLong(), input.readLong());
            // The suffix is omitted when the backend has no LuckPerms data.
            String suffix = input.available() > 0 ? input.readUTF() : null;

            Player player = connection.getPlayer();
            if (!player.getUniqueId().equals(playerId)) return;

            companions.put(playerId, connection);
            luckPerms.setResolvedSuffix(player, suffix);
        } catch (IOException e) {
            logger.warn("Received invalid Crosschat metadata message.");
        }
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        forget(event.getPlayer().getUniqueId());
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        forget(event.getPlayer().getUniqueId());
    }

    private void forget(UUID playerId) {
        companions.remove(playerId);
        luckPerms.clearResolvedSuffix(playerId);
    }
}

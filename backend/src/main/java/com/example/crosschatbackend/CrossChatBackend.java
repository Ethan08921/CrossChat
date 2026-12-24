package com.example.crosschatbackend;

import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import me.clip.placeholderapi.PlaceholderAPI;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;

/**
 * Companion backend plugin for Crosschat.
 *
 * <p>It publishes each player's resolved suffix to the proxy, which also tells the
 * proxy that this server has the companion. Before forwarding a chat message the
 * proxy then sends {@code crosschat:suppress} with the sender's UUID, and the
 * local copy of that message is cancelled in favour of the proxy's broadcast.</p>
 *
 * <p>Requires Velocity player information forwarding to be configured.</p>
 */
public class CrossChatBackend extends JavaPlugin {

    /**
     * Channel name must match {@code GlobalChatListener.SUPPRESS_CHANNEL} in
     * the Velocity proxy plugin exactly.
     */
    private static final String CHANNEL = "crosschat:suppress";
    private static final String METADATA_CHANNEL = "crosschat:metadata";

    /**
     * Number of upcoming chat events to suppress per player. A count, because a
     * second message can be announced before the first one's event has fired.
     */
    final Map<UUID, Integer> pendingSuppressions = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        // Register the incoming plugin-message channel
        getServer().getMessenger().registerIncomingPluginChannel(
                this, CHANNEL, this::handleSuppressMessage);
        getServer().getMessenger().registerOutgoingPluginChannel(this, METADATA_CHANNEL);

        // Register the AsyncChatEvent listener
        getServer().getPluginManager().registerEvents(
                new SuppressListener(pendingSuppressions), this);

        getServer().getScheduler().runTaskTimer(this, this::publishMetadata, 20L, 20L);

        getLogger().info("CrossChatBackend enabled — listening on channel: " + CHANNEL);
    }

    private void publishMetadata() {
        LuckPerms luckPerms = getServer().getPluginManager().isPluginEnabled("LuckPerms")
                ? LuckPermsProvider.get() : null;
        boolean placeholderApiEnabled =
                getServer().getPluginManager().isPluginEnabled("PlaceholderAPI");

        for (Player player : Bukkit.getOnlinePlayers()) {
            // Left null without LuckPerms data so the proxy keeps using its own suffix.
            String suffix = null;
            if (luckPerms != null) {
                User user = luckPerms.getUserManager().getUser(player.getUniqueId());
                if (user != null) {
                    String value = user.getCachedData().getMetaData().getSuffix();
                    suffix = value != null ? value : "";
                    if (placeholderApiEnabled) {
                        suffix = PlaceholderAPI.setPlaceholders(player, suffix);
                    }
                }
            }

            try {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                DataOutputStream output = new DataOutputStream(bytes);
                output.writeLong(player.getUniqueId().getMostSignificantBits());
                output.writeLong(player.getUniqueId().getLeastSignificantBits());
                if (suffix != null) output.writeUTF(suffix);
                player.sendPluginMessage(this, METADATA_CHANNEL, bytes.toByteArray());
            } catch (Exception e) {
                getLogger().warning("Failed to publish metadata for " + player.getName());
            }
        }
    }

    @Override
    public void onDisable() {
        getServer().getMessenger().unregisterIncomingPluginChannel(this, CHANNEL);
        getLogger().info("CrossChatBackend disabled.");
    }

    // -------------------------------------------------------------------------
    // Plugin-message handler
    // -------------------------------------------------------------------------

    private void handleSuppressMessage(String channel, org.bukkit.entity.Player player,
                                       byte[] bytes) {
        if (bytes.length < 16) {
            getLogger().warning(
                    "Received malformed suppress message (expected 16 bytes, got "
                    + bytes.length + ")");
            return;
        }

        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            UUID uuid = new UUID(in.readLong(), in.readLong());
            pendingSuppressions.merge(uuid, 1, Integer::sum);
        } catch (Exception e) {
            getLogger().warning("Failed to read suppress message: " + e.getMessage());
        }
    }
}

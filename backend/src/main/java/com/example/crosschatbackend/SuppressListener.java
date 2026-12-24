package com.example.crosschatbackend;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;

/**
 * Cancels the local-chat display of a message that VelocityGlobalChat has
 * already broadcast globally from the proxy.
 *
 * <p>The proxy announces each such message with a {@code crosschat:suppress}
 * plugin message containing the sender's UUID, then forwards the chat packet.</p>
 *
 * <p>Priority is {@link EventPriority#LOWEST} so that if no suppression
 * is pending (e.g. the message was sent locally without going through the proxy)
 * other plugins still see the event at their normal priorities.</p>
 */
public class SuppressListener implements Listener {

    private final Map<UUID, Integer> pendingSuppressions;

    public SuppressListener(Map<UUID, Integer> pendingSuppressions) {
        this.pendingSuppressions = pendingSuppressions;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        boolean[] suppress = {false};
        pendingSuppressions.computeIfPresent(uuid, (id, pending) -> {
            suppress[0] = true;
            return pending > 1 ? pending - 1 : null;
        });
        if (suppress[0]) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pendingSuppressions.remove(event.getPlayer().getUniqueId());
    }
}

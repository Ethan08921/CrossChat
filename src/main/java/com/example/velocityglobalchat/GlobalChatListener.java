package com.example.velocityglobalchat;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.regex.Pattern;
import java.nio.ByteBuffer;
import java.util.UUID;

/**
 * Listens for proxy chat events and broadcasts formatted messages without
 * cancelling signed chat packets, which modern Minecraft clients reject.
 */
public class GlobalChatListener {

    static final MinecraftChannelIdentifier SUPPRESS_CHANNEL =
            MinecraftChannelIdentifier.from("crosschat:suppress");

    /**
     * Detects common MiniMessage tag patterns such as {@code <red>}, {@code </bold>},
     * {@code <#ff0000>}, {@code <!italic>}, {@code <gradient:red:blue>}.
     * Used to auto-select the correct Adventure deserializer.
     */
    private static final Pattern MINI_MESSAGE_TAG =
            Pattern.compile("<[!/]?[a-zA-Z#][a-zA-Z0-9_:#.-]*(?::[^>]*)?>", Pattern.CASE_INSENSITIVE);

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY =
            LegacyComponentSerializer.legacyAmpersand();

    private final ProxyServer server;
    private final Config config;
    private final LuckPermsHook luckPerms;

    public GlobalChatListener(ProxyServer server, Config config, LuckPermsHook luckPerms) {
        this.server   = server;
        this.config   = config;
        this.luckPerms = luckPerms;
    }

    // -------------------------------------------------------------------------
    // Event handler
    // -------------------------------------------------------------------------

    @Subscribe(order = PostOrder.LAST)
    public void onPlayerChat(PlayerChatEvent event) {
        if (!config.isEnabled()) return;

        Player player = event.getPlayer();

        ServerConnection currentServer = player.getCurrentServer().orElse(null);
        if (currentServer == null) return;
        String serverName = currentServer.getServerInfo().getName();

        // Check sender's server is included in the configured list
        if (!config.getServers().isEmpty()
                && !config.getServers().contains(serverName.toLowerCase())) {
            return;
        }

        String prefix      = luckPerms.getPrefix(player);
        String suffix      = luckPerms.getSuffix(player);
        String group       = luckPerms.getGroup(player);
        String message     = event.getMessage();
        String displayName = config.getDisplayName(serverName);

        Component formatted = buildComponent(displayName, player.getUsername(), prefix, suffix, group, message);

        boolean backendEchoSuppressed = currentServer.sendPluginMessage(
                SUPPRESS_CHANNEL, suppressionPayload(player.getUniqueId()));
        broadcast(formatted, player.getUniqueId(), serverName, backendEchoSuppressed);

        // Forward as unsigned chat; denying a signed chat packet disconnects the sender.
        event.setResult(forwardingResult(message));
    }

    static PlayerChatEvent.ChatResult forwardingResult(String message) {
        return PlayerChatEvent.ChatResult.message(message);
    }

    static byte[] suppressionPayload(UUID playerId) {
        return ByteBuffer.allocate(16)
                .putLong(playerId.getMostSignificantBits())
                .putLong(playerId.getLeastSignificantBits())
                .array();
    }

    static boolean shouldBroadcastTo(String recipientServer, UUID recipientId,
                                     String senderServer, UUID senderId,
                                     boolean backendEchoSuppressed) {
        if (senderId.equals(recipientId)) return false;
        return backendEchoSuppressed || !senderServer.equalsIgnoreCase(recipientServer);
    }

    // -------------------------------------------------------------------------
    // Formatting
    // -------------------------------------------------------------------------

    /**
     * Builds the final Adventure Component.
     *
     * <p>The format string is split at {@code {message}} so the player's message
     * content is always inserted as a plain-text Component — this prevents
     * players from injecting colour codes or MiniMessage tags into the chat
     * format and impersonating prefixes or formatting other players' names.</p>
     */
    private Component buildComponent(String serverName, String playerName,
                                     String prefix, String suffix, String group, String message) {
        String format = config.getFormat();

        // Split at the {message} placeholder (max 2 parts)
        String[] parts = format.split("\\{message\\}", 2);

        String prefixPart = applyPlaceholders(parts[0], serverName, playerName, prefix, suffix, group);
        String suffixPart = parts.length > 1
            ? applyPlaceholders(parts[1], serverName, playerName, prefix, suffix, group)
                : "";

        Component prefixComp  = deserialize(prefixPart);
        Component messageComp = Component.text(message);   // always plain — no injection
        Component suffixComp  = suffixPart.isEmpty()
                ? Component.empty()
                : deserialize(suffixPart);

        return prefixComp.append(messageComp).append(suffixComp);
    }

    private static String applyPlaceholders(String text, String serverName,
                            String playerName, String prefix,
                            String suffix, String group) {
        return text
                .replace("{server}",  serverName)
                .replace("{player}",  playerName)
            .replace("{prefix}",  prefix)
            .replace("{suffix}",  suffix)
            .replace("{group}",   group);
    }

    /**
     * Auto-detects the format used in the string and returns the appropriate
     * Adventure Component:
     * <ul>
     *   <li>MiniMessage — if the text contains {@code <tag>} patterns</li>
     *   <li>Legacy {@code &} codes — otherwise (the default config style)</li>
     * </ul>
     */
    static Component deserialize(String text) {
        if (text.isEmpty()) return Component.empty();
        if (!MINI_MESSAGE_TAG.matcher(text).find() && !containsLegacyHexColor(text)) {
            return LEGACY.deserialize(text);
        }

        StringBuilder mm = new StringBuilder(text.length() * 2);
        String activeLegacy = null;

        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);

            if (ch == '&' && i + 1 < text.length()) {
                String tag = legacyToMiniMessageTag(text, i);
                if (tag != null) {
                    if ("<reset>".equals(tag)) {
                        if (activeLegacy != null) {
                            mm.append(closeLegacyTag(activeLegacy));
                            activeLegacy = null;
                        }
                        mm.append("<reset>");
                        i++;
                        continue;
                    }
                    if (activeLegacy != null && !activeLegacy.equals(tag)) {
                        mm.append(closeLegacyTag(activeLegacy));
                        activeLegacy = null;
                    }
                    mm.append(tag);
                    activeLegacy = tag;
                    i += legacyCodeLength(text, i) - 1;
                    continue;
                }
            }

            if (activeLegacy != null && ch == ' ') {
                int next = i + 1;
                while (next < text.length() && Character.isWhitespace(text.charAt(next))) {
                    next++;
                }
                if (next < text.length() && text.charAt(next) == '<') {
                    int end = text.indexOf('>', next);
                    if (end > next) {
                        String token = text.substring(next, end + 1);
                        if (MINI_MESSAGE_TAG.matcher(token).matches()) {
                            mm.append(closeLegacyTag(activeLegacy));
                            activeLegacy = null;
                            i = next - 1;
                            continue;
                        }
                    }
                }
            }

            if (ch == '<') {
                int end = text.indexOf('>', i);
                if (end > i) {
                    String token = text.substring(i, end + 1);
                    if (MINI_MESSAGE_TAG.matcher(token).matches()) {
                        if (activeLegacy != null) {
                            mm.append(closeLegacyTag(activeLegacy));
                            activeLegacy = null;
                        }
                        mm.append(token);
                        i = end;
                        continue;
                    }
                }
            }

            mm.append(ch);
        }

        if (activeLegacy != null) {
            mm.append(closeLegacyTag(activeLegacy));
        }

        return MINI_MESSAGE.deserialize(mm.toString());
    }

    private static boolean containsLegacyHexColor(String text) {
        for (int i = 0; i + 1 < text.length(); i++) {
            if (text.charAt(i) == '&' && legacyToMiniMessageTag(text, i) != null
                    && legacyCodeLength(text, i) > 2) {
                return true;
            }
        }
        return false;
    }

    private static int legacyCodeLength(String text, int index) {
        return switch (Character.toLowerCase(text.charAt(index + 1))) {
            case '#' -> 8;
            case 'x' -> 14;
            default -> 2;
        };
    }

    private static String legacyToMiniMessageTag(String text, int index) {
        char code = Character.toLowerCase(text.charAt(index + 1));
        if (code == '#' && index + 8 <= text.length()
                && isHex(text, index + 2, 6)) {
            return "<#" + text.substring(index + 2, index + 8) + ">";
        }
        if (code == 'x' && index + 14 <= text.length()) {
            StringBuilder hex = new StringBuilder(6);
            for (int digit = 0; digit < 6; digit++) {
                int digitIndex = index + 2 + digit * 2;
                if (text.charAt(digitIndex) != '&'
                        || !isHex(text, digitIndex + 1, 1)) {
                    return null;
                }
                hex.append(text.charAt(digitIndex + 1));
            }
            return "<#" + hex + ">";
        }
        return switch (code) {
            case '0' -> "<black>";
            case '1' -> "<dark_blue>";
            case '2' -> "<dark_green>";
            case '3' -> "<dark_aqua>";
            case '4' -> "<dark_red>";
            case '5' -> "<dark_purple>";
            case '6' -> "<gold>";
            case '7' -> "<gray>";
            case '8' -> "<dark_gray>";
            case '9' -> "<blue>";
            case 'a' -> "<green>";
            case 'b' -> "<aqua>";
            case 'c' -> "<red>";
            case 'd' -> "<light_purple>";
            case 'e' -> "<yellow>";
            case 'f' -> "<white>";
            case 'k' -> "<obfuscated>";
            case 'l' -> "<bold>";
            case 'm' -> "<strikethrough>";
            case 'n' -> "<underlined>";
            case 'o' -> "<italic>";
            case 'r' -> "<reset>";
            default -> null;
        };
    }

    private static boolean isHex(String text, int index, int length) {
        for (int i = index; i < index + length; i++) {
            if (Character.digit(text.charAt(i), 16) < 0) return false;
        }
        return true;
    }

    private static String closeLegacyTag(String tag) {
        if (tag.startsWith("<#")) return "</" + tag.substring(1);
        return switch (tag) {
            case "<black>" -> "</black>";
            case "<dark_blue>" -> "</dark_blue>";
            case "<dark_green>" -> "</dark_green>";
            case "<dark_aqua>" -> "</dark_aqua>";
            case "<dark_red>" -> "</dark_red>";
            case "<dark_purple>" -> "</dark_purple>";
            case "<gold>" -> "</gold>";
            case "<gray>" -> "</gray>";
            case "<dark_gray>" -> "</dark_gray>";
            case "<blue>" -> "</blue>";
            case "<green>" -> "</green>";
            case "<aqua>" -> "</aqua>";
            case "<red>" -> "</red>";
            case "<light_purple>" -> "</light_purple>";
            case "<yellow>" -> "</yellow>";
            case "<white>" -> "</white>";
            case "<obfuscated>" -> "</obfuscated>";
            case "<bold>" -> "</bold>";
            case "<strikethrough>" -> "</strikethrough>";
            case "<underlined>" -> "</underlined>";
            case "<italic>" -> "</italic>";
            default -> "";
        };
    }

    // -------------------------------------------------------------------------
    // Broadcasting
    // -------------------------------------------------------------------------

    /**
        * Sends the component to eligible players other than the sender. The sender
        * sees the client's optimistic local chat render; if the backend companion
        * is unavailable, the source server's normal chat is left untouched.
     *
     * <p>Recipients are filtered so only players on servers in the configured
     * {@code servers} list receive the message; an empty list means all
     * servers.</p>
     */
    private void broadcast(Component component, UUID senderId, String senderServer,
                          boolean backendEchoSuppressed) {
        for (Player p : server.getAllPlayers()) {
            String recipientServer = p.getCurrentServer()
                    .map(conn -> conn.getServerInfo().getName())
                    .orElse(null);
            if (recipientServer == null || !shouldBroadcastTo(recipientServer,
                    p.getUniqueId(), senderServer, senderId, backendEchoSuppressed)) {
                continue;
            }
            if (config.getServers().isEmpty()) {
                p.sendMessage(component);
            } else {
                if (config.getServers().contains(recipientServer.toLowerCase())) {
                    p.sendMessage(component);
                }
            }
        }
    }
}

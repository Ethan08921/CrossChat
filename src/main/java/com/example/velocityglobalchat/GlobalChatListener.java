package com.example.velocityglobalchat;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Listens for proxy chat events and broadcasts formatted messages without
 * cancelling or modifying them, as Velocity disconnects signed-chat clients
 * when a plugin does either.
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

    /** Stands in for {message} while the format is parsed; a Unicode noncharacter. */
    private static final String MESSAGE_MARKER = "\uFDD0";

    private static final Set<String> DECORATION_TAGS = Set.of(
            "<bold>", "<italic>", "<underlined>", "<strikethrough>", "<obfuscated>");

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY =
            LegacyComponentSerializer.legacyAmpersand();

    private final ProxyServer server;
    private final Config config;
    private final LuckPermsHook luckPerms;
    private final CompanionTracker companions;

    public GlobalChatListener(ProxyServer server, Config config, LuckPermsHook luckPerms,
                              CompanionTracker companions) {
        this.server     = server;
        this.config     = config;
        this.luckPerms  = luckPerms;
        this.companions = companions;
    }

    // -------------------------------------------------------------------------
    // Event handler
    // -------------------------------------------------------------------------

    // Runs last so that mutes and message filters have already had their say.
    @Subscribe(priority = Short.MIN_VALUE + 1)
    public void onPlayerChat(PlayerChatEvent event) {
        if (!config.isEnabled() || !event.getResult().isAllowed()) return;

        Player player = event.getPlayer();

        ServerConnection currentServer = player.getCurrentServer().orElse(null);
        if (currentServer == null) return;
        String serverName = currentServer.getServerInfo().getName();

        // Check sender's server is included in the configured list
        if (!isParticipating(serverName)) return;

        Component formatted = render(
                config.getFormat(),
                config.getDisplayName(serverName),
                player.getUsername(),
                luckPerms.getPrefix(player),
                luckPerms.getSuffix(player),
                luckPerms.getGroup(player),
                event.getResult().getMessage().orElse(event.getMessage()));

        boolean backendEchoSuppressed = companions.isActive(player.getUniqueId(), currentServer)
                && currentServer.sendPluginMessage(
                        SUPPRESS_CHANNEL, suppressionPayload(player.getUniqueId()));
        broadcast(formatted, serverName, backendEchoSuppressed);
    }

    private boolean isParticipating(String serverName) {
        return config.getServers().isEmpty()
                || config.getServers().contains(serverName.toLowerCase(Locale.ROOT));
    }

    static byte[] suppressionPayload(UUID playerId) {
        return ByteBuffer.allocate(16)
                .putLong(playerId.getMostSignificantBits())
                .putLong(playerId.getLeastSignificantBits())
                .array();
    }

    static boolean shouldBroadcastTo(String recipientServer, String senderServer,
                                     boolean backendEchoSuppressed) {
        // Without suppression the backend already shows its own chat to everyone on it,
        // including the sender. With suppression nobody there sees it, so send to all.
        return backendEchoSuppressed || !senderServer.equalsIgnoreCase(recipientServer);
    }

    // -------------------------------------------------------------------------
    // Formatting
    // -------------------------------------------------------------------------

    /**
     * Builds the final Adventure Component.
     *
     * <p>{@code {message}} is swapped for a marker while the format is parsed and
     * replaced afterwards, so the player's message is always plain text (no colour
     * or MiniMessage injection) yet takes the style surrounding the placeholder.</p>
     */
    static Component render(String format, String serverName, String playerName,
                            String prefix, String suffix, String group, String message) {
        String template = format.contains("{message}") ? format : format + "{message}";
        String text = applyPlaceholders(template.replace("{message}", MESSAGE_MARKER),
                serverName, playerName, prefix, suffix, group);

        return deserialize(text).replaceText(builder -> builder
                .matchLiteral(MESSAGE_MARKER)
                .replacement(Component.text(message)));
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
        // PlaceholderAPI returns section-sign codes, which MiniMessage rejects.
        text = text.replace('\u00a7', '&');
        if (!MINI_MESSAGE_TAG.matcher(text).find() && !containsLegacyHexColor(text)) {
            return LEGACY.deserialize(text);
        }

        StringBuilder mm = new StringBuilder(text.length() * 2);
        Deque<String> activeLegacy = new ArrayDeque<>();

        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);

            if (ch == '&' && i + 1 < text.length()) {
                String tag = legacyToMiniMessageTag(text, i);
                if (tag != null) {
                    // As in legacy chat, decorations stack while colours and reset clear.
                    if (!DECORATION_TAGS.contains(tag)) closeLegacyTags(mm, activeLegacy);
                    mm.append(tag);
                    if (!"<reset>".equals(tag)) activeLegacy.push(tag);
                    i += legacyCodeLength(text, i) - 1;
                    continue;
                }
            }

            if (ch == '<') {
                int end = text.indexOf('>', i);
                if (end > i) {
                    String token = text.substring(i, end + 1);
                    if (MINI_MESSAGE_TAG.matcher(token).matches()) {
                        closeLegacyTags(mm, activeLegacy);
                        mm.append(token);
                        i = end;
                        continue;
                    }
                }
            }

            mm.append(ch);
        }

        closeLegacyTags(mm, activeLegacy);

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

    private static void closeLegacyTags(StringBuilder mm, Deque<String> active) {
        while (!active.isEmpty()) {
            mm.append("</").append(active.pop().substring(1));
        }
    }

    // -------------------------------------------------------------------------
    // Broadcasting
    // -------------------------------------------------------------------------

    /**
     * Sends the component to players on participating servers; an empty
     * {@code servers} list means all servers.
     */
    private void broadcast(Component component, String senderServer,
                           boolean backendEchoSuppressed) {
        for (Player p : server.getAllPlayers()) {
            String recipientServer = p.getCurrentServer()
                    .map(conn -> conn.getServerInfo().getName())
                    .orElse(null);
            if (recipientServer != null && isParticipating(recipientServer)
                    && shouldBroadcastTo(recipientServer, senderServer, backendEchoSuppressed)) {
                p.sendMessage(component);
            }
        }
    }
}

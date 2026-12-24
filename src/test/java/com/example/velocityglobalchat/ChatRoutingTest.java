package com.example.velocityglobalchat;

import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.plugin.PluginManager;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.ChannelIdentifier;
import com.velocitypowered.api.proxy.messages.ChannelMessageSink;
import com.velocitypowered.api.proxy.messages.ChannelMessageSource;
import com.velocitypowered.api.proxy.server.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Drives the listeners end to end against stand-in proxy objects. */
class ChatRoutingTest {

    @TempDir
    Path directory;

    private final List<Player> online = new ArrayList<>();
    private LuckPermsHook luckPerms;
    private CompanionTracker companions;
    private GlobalChatListener listener;
    private TestPlayer sender;
    private TestPlayer neighbour;
    private TestPlayer remote;

    private static final class TestPlayer {
        final UUID id = UUID.randomUUID();
        final List<String> received = new ArrayList<>();
        final List<String> backendChannels = new ArrayList<>();
        ServerConnection connection;
        Player player;
    }

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, BiFunction<String, Object[], Object> behaviour) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> type.getSimpleName();
                    default -> behaviour.apply(method.getName(), args);
                });
    }

    private TestPlayer join(String serverName) {
        TestPlayer test = new TestPlayer();
        ServerInfo info = new ServerInfo(serverName, InetSocketAddress.createUnresolved("localhost", 1));
        test.connection = fake(ServerConnection.class, (method, args) -> switch (method) {
            case "getServerInfo" -> info;
            case "getPlayer" -> test.player;
            case "sendPluginMessage" -> {
                test.backendChannels.add(((ChannelIdentifier) args[0]).getId());
                yield true;
            }
            default -> null;
        });
        test.player = fake(Player.class, (method, args) -> switch (method) {
            case "getUniqueId" -> test.id;
            case "getUsername" -> "Steve";
            case "getCurrentServer" -> Optional.of(test.connection);
            case "sendMessage" -> {
                test.received.add(PlainTextComponentSerializer.plainText()
                        .serialize((Component) args[0]));
                yield null;
            }
            default -> null;
        });
        online.add(test.player);
        return test;
    }

    @BeforeEach
    void setUp() throws IOException {
        PluginManager plugins = fake(PluginManager.class, (method, args) -> Optional.empty());
        ProxyServer server = fake(ProxyServer.class, (method, args) -> switch (method) {
            case "getPluginManager" -> plugins;
            case "getAllPlayers" -> online;
            default -> null;
        });
        Logger logger = fake(Logger.class, (method, args) -> null);
        Path config = directory.resolve("config.yml");
        Files.writeString(config, "format: \"{player}{suffix}: {message}\"\n");

        luckPerms = new LuckPermsHook(server, logger);
        companions = new CompanionTracker(luckPerms, logger);
        listener = new GlobalChatListener(server, new Config(config), luckPerms, companions);
        sender = join("survival");
        neighbour = join("survival");
        remote = join("hub");
    }

    private PluginMessageEvent publish(ChannelMessageSource source, UUID playerId, String suffix)
            throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeLong(playerId.getMostSignificantBits());
        output.writeLong(playerId.getLeastSignificantBits());
        if (suffix != null) output.writeUTF(suffix);
        ChannelMessageSink target = fake(ChannelMessageSink.class, (method, args) -> null);
        PluginMessageEvent event = new PluginMessageEvent(
                source, target, CompanionTracker.METADATA_CHANNEL, bytes.toByteArray());
        companions.onPluginMessage(event);
        return event;
    }

    private PlayerChatEvent chat() {
        PlayerChatEvent event = new PlayerChatEvent(sender.player, "hi");
        listener.onPlayerChat(event);
        return event;
    }

    @Test
    void withoutCompanionOnlyOtherServersReceiveTheBroadcast() {
        chat();

        assertEquals(List.of(), sender.received);
        assertEquals(List.of(), neighbour.received);
        assertEquals(List.of("Steve: hi"), remote.received);
        assertEquals(List.of(), sender.backendChannels);
    }

    @Test
    void withCompanionEveryoneIncludingTheSenderReceivesTheBroadcast() throws IOException {
        publish(sender.connection, sender.id, " [VIP]");

        chat();

        for (TestPlayer player : List.of(sender, neighbour, remote)) {
            assertEquals(List.of("Steve [VIP]: hi"), player.received);
        }
        assertEquals(List.of("crosschat:suppress"), sender.backendChannels);
    }

    @Test
    void metadataSentByAClientIsIgnoredAndNotForwarded() throws IOException {
        PluginMessageEvent event = publish(neighbour.player, sender.id, " [Admin]");

        chat();

        assertFalse(event.getResult().isAllowed());
        assertEquals(List.of("Steve: hi"), remote.received);
        assertEquals(List.of(), sender.backendChannels);
    }

    @Test
    void backendCannotSetAnotherPlayersSuffix() throws IOException {
        publish(neighbour.connection, sender.id, " [Admin]");

        chat();

        assertEquals(List.of("Steve: hi"), remote.received);
    }

    @Test
    void metadataWithoutSuffixStillDetectsTheCompanion() throws IOException {
        publish(sender.connection, sender.id, null);

        chat();

        assertEquals(List.of("Steve: hi"), sender.received);
    }

    @Test
    void chatDeniedByAnotherPluginIsNotBroadcast() {
        PlayerChatEvent event = new PlayerChatEvent(sender.player, "hi");
        deny(event);

        listener.onPlayerChat(event);

        assertEquals(List.of(), remote.received);
        assertFalse(event.getResult().isAllowed());
    }

    @Test
    void allowedChatIsLeftUntouched() {
        PlayerChatEvent event = chat();

        assertTrue(event.getResult().isAllowed());
        assertEquals(Optional.empty(), event.getResult().getMessage());
    }

    @SuppressWarnings("deprecation")
    private static void deny(PlayerChatEvent event) {
        event.setResult(PlayerChatEvent.ChatResult.denied());
    }
}

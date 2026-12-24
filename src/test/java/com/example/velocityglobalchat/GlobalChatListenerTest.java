package com.example.velocityglobalchat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlobalChatListenerTest {

    /** Flattens a component into one entry per character: the character and its effective style. */
    private static List<String> styled(Component component) {
        List<String> out = new ArrayList<>();
        collect(component, Style.empty(), out);
        return out;
    }

    private static void collect(Component component, Style inherited, List<String> out) {
        Style style = component.style().merge(inherited, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (component instanceof TextComponent text) {
            for (char ch : text.content().toCharArray()) {
                out.add(ch + "|" + style.color()
                        + "|" + (style.decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE));
            }
        }
        component.children().forEach(child -> collect(child, style, out));
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Test
    void spaceBeforeMiniMessageTagIsKept() {
        assertEquals("Player fencraft",
                plain(GlobalChatListener.deserialize("&7Player <red>fencraft</red>")));
    }

    @Test
    void legacyDecorationKeepsColorWhenMixedWithMiniMessage() {
        Component parsed = GlobalChatListener.deserialize("&a&lSMP<red>!</red>");

        assertEquals(
                styled(Component.text()
                        .append(Component.text("SMP", NamedTextColor.GREEN, TextDecoration.BOLD))
                        .append(Component.text("!", NamedTextColor.RED))
                        .build()),
                styled(parsed));
    }

    @Test
    void sectionSignColorsFromPlaceholderApiAreSupported() {
        Component parsed = GlobalChatListener.deserialize("\u00a7a[VIP]<bold>x</bold>");

        assertEquals(
                styled(Component.text()
                        .append(Component.text("[VIP]", NamedTextColor.GREEN))
                        .append(Component.text("x").decorate(TextDecoration.BOLD))
                        .build()),
                styled(parsed));
    }

    @Test
    void suppressionPayloadContainsPlayerUuid() {
        UUID playerId = UUID.fromString("9b68dc5d-e8b1-49cd-a95e-40a39e87c373");
        ByteBuffer payload = ByteBuffer.wrap(GlobalChatListener.suppressionPayload(playerId));

        assertEquals(playerId.getMostSignificantBits(), payload.getLong());
        assertEquals(playerId.getLeastSignificantBits(), payload.getLong());
    }

    @Test
    void sourceServerIsNotProxyBroadcastWhenCompanionIsUnavailable() {
        assertFalse(GlobalChatListener.shouldBroadcastTo("survival", "Survival", false));
        assertTrue(GlobalChatListener.shouldBroadcastTo("lobby", "Survival", false));
    }

    @Test
    void sourceServerIsProxyBroadcastWhenCompanionSuppressesEcho() {
        assertTrue(GlobalChatListener.shouldBroadcastTo("Survival", "survival", true));
    }

    @Test
    void messageTakesTheStyleAroundItsPlaceholder() {
        for (String format : List.of("&7{message}", "<gray>{message}</gray>")) {
            assertEquals(
                    styled(Component.text("hi", NamedTextColor.GRAY)),
                    styled(GlobalChatListener.render(format, "", "", "", "", "", "hi")));
        }
    }

    @Test
    void messageIsNeverParsedForFormatting() {
        Component parsed = GlobalChatListener.render(
                "<gray>{player}: {message}</gray>", "", "Steve", "", "", "", "<red>&ax {player}");

        assertEquals("Steve: <red>&ax {player}", plain(parsed));
    }
    @Test
    void mixedLegacyAndMiniMessageFormattingShouldBlendWithoutLosingColors() {
        Component parsed = GlobalChatListener.deserialize("&8[&bHub&8] &7Player <red>fencraft</red>");

        assertEquals(
                Component.text()
                        .append(Component.text("[", NamedTextColor.DARK_GRAY))
                        .append(Component.text("Hub", NamedTextColor.AQUA))
                        .append(Component.text("] ", NamedTextColor.DARK_GRAY))
                        .append(Component.text("Player ", NamedTextColor.GRAY))
                        .append(Component.text("fencraft", NamedTextColor.RED))
                        .build(),
                parsed
        );
    }

    @Test
    void legacyHexColorCodesAreDeserialized() {
        TextColor color = TextColor.color(0x12ABEF);

        assertEquals(
                Component.text("Hex", color),
                GlobalChatListener.deserialize("&#12ABEFHex")
        );
        assertEquals(
                Component.text("Hex", color),
                GlobalChatListener.deserialize("&x&1&2&A&B&E&FHex")
        );
    }

    @Test
    void legacyHexColorCanBeMixedWithOtherLegacyColors() {
        Component parsed = GlobalChatListener.deserialize("&7Player &#12ABEFHex");

        assertEquals(
                Component.text()
                        .append(Component.text("Player ", NamedTextColor.GRAY))
                        .append(Component.text("Hex", TextColor.color(0x12ABEF)))
                        .build(),
                parsed
        );
    }

    @Test
    void legacyHexColorCanBeFollowedByMiniMessageFormatting() {
        Component parsed = GlobalChatListener.deserialize("&#12ABEFHex<red>Red</red>");

        assertEquals(
                Component.text()
                        .append(Component.text("Hex", TextColor.color(0x12ABEF)))
                        .append(Component.text("Red", NamedTextColor.RED))
                        .build(),
                parsed
        );
    }
}

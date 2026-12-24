package com.example.velocityglobalchat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlobalChatListenerTest {

    @Test
    void forwardingResultPreservesMessageWithoutDenyingSignedChat() {
        String message = "hello";
        var result = GlobalChatListener.forwardingResult(message);

        assertTrue(result.isAllowed());
        assertEquals(message, result.getMessage().orElseThrow());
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
        UUID senderId = UUID.randomUUID();

        assertFalse(GlobalChatListener.shouldBroadcastTo(
                "survival", UUID.randomUUID(), "Survival", senderId, false));
        assertTrue(GlobalChatListener.shouldBroadcastTo(
                "lobby", UUID.randomUUID(), "Survival", senderId, false));
        assertFalse(GlobalChatListener.shouldBroadcastTo(
                "lobby", senderId, "Survival", senderId, true));
    }

    @Test
    void sourceServerIsProxyBroadcastWhenCompanionSuppressesEcho() {
        assertTrue(GlobalChatListener.shouldBroadcastTo(
                "Survival", UUID.randomUUID(), "survival", UUID.randomUUID(), true));
    }

    @Test
    void mixedLegacyAndMiniMessageFormattingShouldBlendWithoutLosingColors() {
        Component parsed = GlobalChatListener.deserialize("&8[&bHub&8] &7Player <red>fencraft</red>");

        assertEquals(
                Component.text()
                        .append(Component.text("[", NamedTextColor.DARK_GRAY))
                        .append(Component.text("Hub", NamedTextColor.AQUA))
                        .append(Component.text("] ", NamedTextColor.DARK_GRAY))
                        .append(Component.text("Player", NamedTextColor.GRAY))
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

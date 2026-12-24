package com.example.velocityglobalchat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigTest {

    @TempDir
    Path directory;

    private Config load(String yaml) throws IOException {
        Path path = directory.resolve("config.yml");
        Files.writeString(path, yaml);
        return new Config(path);
    }

    @Test
    void inlineCommentsAreNotPartOfValues() throws IOException {
        Config config = load("""
                enabled: true # keep on
                format: "&7{player} #1: {message}" # the "chat" format
                servers: # participating
                  hub: "&bHUB" # lobby
                  survival: SMP # unquoted
                """);

        assertTrue(config.isEnabled());
        assertEquals("&7{player} #1: {message}", config.getFormat());
        assertEquals(Set.of("hub", "survival"), config.getServers());
        assertEquals("&bHUB", config.getDisplayName("Hub"));
        assertEquals("SMP", config.getDisplayName("survival"));
    }

    @Test
    void disabledWithInlineCommentIsDisabled() throws IOException {
        assertFalse(load("enabled: false # off for now\n").isEnabled());
    }

    @Test
    void generatedDefaultConfigMatchesBundledDefaults() throws IOException {
        Path path = directory.resolve("config.yml");

        Config firstRun = new Config(path);
        Config reloaded = new Config(path);

        assertEquals(reloaded.getServers(), firstRun.getServers());
        assertEquals(reloaded.getFormat(), firstRun.getFormat());
        assertEquals("&8[&b{server}&8] &7{prefix}{player}{suffix}&f: {message}",
                reloaded.getFormat());
        assertEquals(Set.of("hub", "survival", "farming"), reloaded.getServers());
    }
}

package com.example.velocityglobalchat;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Plugin(
        id = "crosschat",
        name = "Crosschat",
        version = "2.0.0",
        description = "Global cross-server chat for Velocity",
        authors = {"Ethan0892"},
        dependencies = {@Dependency(id = "luckperms", optional = true)}
)
public class VelocityGlobalChat {

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;

    private Config config;

    @Inject
    public VelocityGlobalChat(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory.getParent().resolve("Crosschat");
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent event) {
        try {
            Files.createDirectories(dataDirectory);
            config = new Config(dataDirectory.resolve("config.yml"));
            logger.info("Config loaded. Format: {}", config.getFormat());
        } catch (IOException e) {
            logger.error("Failed to load config — plugin functionality disabled: {}", e.getMessage());
            return;
        }

        LuckPermsHook luckPermsHook = new LuckPermsHook(server, logger);
        CompanionTracker companions = new CompanionTracker(luckPermsHook, logger);
        server.getChannelRegistrar().register(
                CompanionTracker.METADATA_CHANNEL, GlobalChatListener.SUPPRESS_CHANNEL);
        server.getEventManager().register(this, companions);
        server.getEventManager().register(
                this, new GlobalChatListener(server, config, luckPermsHook, companions));

        logger.info("Crosschat enabled.");
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        logger.info("Crosschat disabled.");
    }
}

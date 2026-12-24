# Crosschat

A Velocity 4.x proxy plugin named `Crosschat` that routes chat from every backend server into a single global channel, visible to all connected players in real time.

---

## Features

- **Cross-server chat** — messages sent on any backend server are broadcast to all players on all (configured) servers
- **Fully customisable format** — edit `config.yml` with your own colour codes and placeholders
- **`&` legacy codes and MiniMessage** — auto-detected, including both legacy hex color formats
- **LuckPerms integration** — optional; prefixes, suffixes, and primary groups are available as placeholders
- **PlaceholderAPI suffix support** — the optional backend companion resolves placeholders inside LuckPerms suffixes before forwarding them to the proxy
- **Signed-chat safe** — the proxy never cancels or modifies chat, preventing Velocity protocol-state disconnects
- **Server filter** — choose which servers participate; exclude lobby-only or mini-game servers
- **Toggle on/off** — set `enabled: false` and restart the proxy

---

## Requirements

| Requirement | Version |
|---|---|
| Java | 25 or later |
| Velocity | 4.x (built against 4.4.1) |
| LuckPerms *(optional)* | 5.x |
| PlaceholderAPI *(optional, backend)* | 2.12.3+ |
| Paper/Purpur companion *(recommended)* | 26.1+ |

Velocity 3.x / Java 17 servers should use version 1.3.8.

---

## Installation

1. Download `Crosschat-2.0.0.jar` from [Releases](../../releases)
2. Drop it into your Velocity `plugins/` folder
3. Restart the proxy — `plugins/Crosschat/config.yml` is created automatically
4. Configure [Velocity player information forwarding](https://docs.papermc.io/velocity/player-information-forwarding/) for your backends.
5. For formatted chat on the source server, install the `CrossChatBackend` companion from the same release on each Paper/Purpur backend. Without it, source-server chat uses the backend's normal format; other participating servers still receive CrossChat broadcasts. The proxy detects the companion about a second after a player joins a backend.
6. To resolve backend PlaceholderAPI values in suffixes, install the companion with PlaceholderAPI, LuckPerms and the relevant expansion
7. Edit the config to taste, then restart again

---

## Building from source

Requirements: **JDK 25+**, **Maven 3.9+**

```bash
git clone https://github.com/Ethan0892/CrossChat.git
cd CrossChat
mvn clean package
# → target/Crosschat-2.0.0.jar
mvn -f backend/pom.xml clean package
# → backend/target/crosschatbackend-2.0.0.jar
```

---

## Configuration

`plugins/Crosschat/config.yml`

```yaml
# Enable or disable the plugin entirely
enabled: true

# Chat format — placeholders:
#   {server}  — backend server name (e.g. HUB, SURVIVAL)
#   {player}  — sender's Minecraft username
#   {prefix}  — LuckPerms prefix (empty if LuckPerms is absent)
#   {suffix}  — LuckPerms suffix (empty if LuckPerms is absent)
#   {group}   — LuckPerms primary group (empty if LuckPerms is absent)
#   {message} — the chat message (always plain text — injection-safe)
#
# Use & colour codes (including &#RRGGBB and &x&R&R&G&G&B&B) or MiniMessage tags.
format: "&8[&b{server}&8] &7{prefix}{player}{suffix}&f: {message}"

# Servers that participate in global chat.
# Players on servers NOT listed here neither see nor send global messages.
# Leave the list empty to include ALL servers.
servers:
  - hub
  - survival
  - farming
```

### Format examples

| Style | Example |
|---|---|
| Legacy `&` codes | `&8[&b{server}&8] &7{prefix}{player}&f: {message}` |
| Legacy hex color | `&#12ABEFHex color` or `&x&1&2&A&B&E&FHex color` |
| MiniMessage | `<dark_gray>[<aqua>{server}</aqua>]</dark_gray> <gray>{prefix}{player}</gray><white>: {message}</white>` |

> **Note:** Player message content is always inserted as plain text regardless of the format style, preventing colour-code injection by players.

---

## How it works

1. `PlayerChatEvent` fires on the proxy when a player sends a chat message
2. The handler resolves the player's current backend server via `player.getCurrentServer()`
3. The format string is rendered using the Adventure API (legacy or MiniMessage)
4. The component is broadcast to all players whose current server is in the configured `servers` list
5. The chat event is left untouched, so the backend receives the original message. Chat already denied by another plugin is not broadcast.
6. If the sender's backend has the Paper/Purpur companion, the proxy asks it to suppress its local copy and broadcasts to the source server too. Otherwise it leaves source-server chat to the backend and broadcasts only to other participating servers.

---

## Project structure

```
src/main/java/com/example/velocityglobalchat/
├── VelocityGlobalChat.java    — @Plugin entry point, initialisation
├── CompanionTracker.java      — backend companion detection and plugin channels
├── Config.java                — config.yml loader/writer
├── GlobalChatListener.java    — PlayerChatEvent handler, formatting, broadcast
└── LuckPermsHook.java         — optional LuckPerms prefix integration
src/main/resources/
└── config.yml                 — default config, written on first start
pom.xml
```

---

## Licence

MIT — see [LICENSE](LICENSE)

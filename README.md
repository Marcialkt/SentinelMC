# SentinelMC 🛡️
### The cleanest all-in-one moderation suite for Paper servers.

[![Modrinth](https://img.shields.io/badge/Modrinth-SentinelMC-00AF5C?style=flat-square&logo=modrinth)](https://modrinth.com/plugin/sentinelmoderation)
[![Paper](https://img.shields.io/badge/Paper-1.20.6--1.21.x%20%7C%2026.x-F7CF0D?style=flat-square)](https://papermc.io)
[![Java](https://img.shields.io/badge/Java-21+-blue?style=flat-square)](https://adoptium.net)
[![License](https://img.shields.io/badge/License-MIT-lightgrey?style=flat-square)](LICENSE)
[![Build](https://github.com/Marcialkt/SentinelMC/actions/workflows/build.yml/badge.svg)](https://github.com/Marcialkt/SentinelMC/actions/workflows/build.yml)
[![Author](https://img.shields.io/badge/Author-MarcialKT-purple?style=flat-square)](https://modrinth.com/user/MarcialKT)

> **One command. Everything in a GUI. Zero TPS impact.**

SentinelMC replaces a pile of separate moderation plugins with a single, polished GUI-driven suite. Staff types `/sentinel` — no commands to memorize, no permission nodes for every action.

---

## ✨ Features at a Glance

### 🔍 Intelligence Panel
- Full player dossier: IP, first join, last seen, ban & warn status
- **Alt account detection** — automatically finds players sharing an IP
- Punishment history of every player: bans, mutes, kicks and warns, with who and when
- Staff note system — attach private notes to any player profile

### ⚔️ Moderation Actions

| Action | Online | Offline |
|--------|:------:|:-------:|
| Ban (10m, 1h, 1d, 7d, 30d or permanent) | ✅ | ✅ |
| Unban | ✅ | ✅ |
| Mute (same lengths, blocks chat and `/msg`) | ✅ | ✅ |
| Unmute | ✅ | ✅ |
| Warn | ✅ | ✅ |
| Kick | ✅ | — |
| Freeze (movement lock) | ✅ | — |
| Shadow Jail (blindness + lock) | ✅ | — |
| Sky Launch | ✅ | — |
| Drain HP | ✅ | — |
| Divine Smite (real lightning) | ✅ | — |
| Ignite | ✅ | — |
| Wither II | ✅ | — |
| Nausea II | ✅ | — |
| Heal | ✅ | — |
| InvSee (live inventory) | ✅ | — |
| EnderChest inspect | ✅ | — |
| Teleport to player | ✅ | — |
| Spectate (exit with /sentinel) | ✅ | — |

### 👤 Staff Personal Tools
- **Vanish** — invisible to players, persists across reconnects and restarts, with no join or quit message
- **Ghost Mode** — look inside any container (view only) with no sound or animation
- **God Mode** — personal invincibility
- **Social Spy** — monitor `/msg`, `/tell`, `/w`, `/whisper`, `/r`, `/reply` and more
- **Staff Chat** — private channel, one click to toggle

### 📣 Player Reports
- Players use `/report <player> <reason>`; online staff get a clickable alert
- Open reports wait in the hub until someone marks them as solved

### 🎖️ Staff Warn System *(Owner only)*
- Issue official warnings to staff members, stored in database
- Configurable warn threshold (default: **3 warns**)
- At threshold → **Demotion GUI** opens automatically
- Owner selects destination rank visually — no commands needed
- **LuckPerms integration** — rank change is instant and automatic
- Warns auto-clear after demotion (configurable)

### 🖥️ Server Ops
- Maintenance mode (blocks non-staff joins)
- Chat lock (silences players)
- World cleanup (day + clear weather in one click)
- Entity purge (drops, arrows, snowballs)

### 📋 Audit Log
- Every ban, mute, kick, warn, freeze and jail in one paged GUI

---

## 📦 Installation

1. Download the latest `SentinelMC-x.y.z.jar` from [Releases](https://github.com/Marcialkt/SentinelMC/releases) or [Modrinth](https://modrinth.com/plugin/sentinelmoderation)
2. Drop it in your server's `plugins/` folder
3. **Restart** the server — do **not** use `/reload`
4. Edit `plugins/SentinelMC/config.yml` with your rank names and preferences
5. Assign permissions (see below)

> **LuckPerms is optional.** All features work without it — only automatic rank demotion requires LuckPerms.

---

## 🔑 Permissions

| Permission | Description | Default |
|------------|-------------|---------|
| `sentinel.use` | Full access to the moderation GUI | `op` |
| `sentinel.exempt` | Can only be punished by an owner or the console | `false` |
| `sentinel.report` | Use `/report` | `true` |
| `sentinel.owner` | Staff Warn panel + rank demotion | `false` |

**Quick setup with LuckPerms:**
```
/lp group mod permission set sentinel.use true
/lp group owner permission set sentinel.owner true
```

---

## ⌨️ Commands

| Command | Description |
|---------|-------------|
| `/sentinel` | Open the moderation hub |
| `/sentinel <player>` | Open that player's profile directly |
| `/sentinel ban <player> <length\|perm> [reason]` | Ban without the menu (`10m`, `2h`, `7d`, `2w`) |
| `/sentinel mute <player> <length\|perm> [reason]` | Mute without the menu |
| `/sentinel unban <player>` / `unmute <player>` | Undo it |
| `/sentinel kick <player> [reason]` | Kick |
| `/sentinel warn <player> <reason>` | Warn |
| `/sentinel history <player>` | Punishment history |
| `/report <player> <reason>` | Report a player to staff (everyone) |
| `/sentinel reload` | Reload `config.yml` (needs `sentinel.owner`, works from console) |
| `/sen` | Alias |
| `/mod` | Alias |
| `/staff` | Alias |

The commands with arguments also work from the server console.

> While spectating, `/sentinel` puts you back where you were, with your previous gamemode.

### ⏳ Temporary bans
Click **Ban** on a player and pick how long:

| Button | Ban length |
|--------|------------|
| 10 minutes / 1 hour / 1 day / 7 days / 30 days | Temporary |
| Permanent | Forever (asks you to confirm) |

Then type the reason in chat, for example `Griefing at spawn`. Type `cancel` to stop.

Expired bans are removed automatically the next time the player joins.

---

## ⚙️ Configuration Highlights

The `config.yml` is thoroughly commented. Key options:

```yaml
# Your LuckPerms group names, highest → lowest
rank-hierarchy:
  - owner
  - admin
  - mod
  - helper
  - member

# Warn threshold for staff demotion
staff-warns:
  max-warns: 3
  clear-after-demotion: true

# Toggle broadcast messages to staff
broadcast:
  bans: true
  kicks: true
  freeze: true

# Customize punishment values
punishments:
  sky-launch:
    velocity-y: 5.5
  divine-smite:
    strike-count: 2

# Fully customizable screens (& color codes supported)
messages:
  ban-screen: "&c&l☠ YOU ARE BANNED\n&7Reason: &f%reason%"
```

---

## 🔌 Compatibility

| | |
|--|--|
| **Server software** | Paper 1.20.6 – 1.21.x and 26.1 – 26.3 (26.x needs Java 25 on the server) |
| **Java** | 21 or higher |
| **LuckPerms** | 5.x — optional (softdepend) |
| **Spigot / CraftBukkit** | ❌ Not supported |

> This plugin uses Paper-specific APIs (`AsyncChatEvent`, Adventure). It will refuse to load on Spigot.

---

## 🏗️ Building from Source

```bash
git clone https://github.com/Marcialkt/SentinelMC
cd SentinelMC
./gradlew build          # Windows: gradlew.bat build
# Output: build/libs/SentinelMC-<version>.jar
```

Test it on a local Paper server with `./gradlew runServer`.

Releases are built automatically: pushing a tag like `v1.1.0` makes GitHub Actions build the jar and attach it to a new release.

---

## 🐛 Issues & Support

Please open a GitHub issue with:
- Paper version (`/version` in-game)
- SentinelMC version
- Full stack trace from `logs/latest.log` (if any)
- Steps to reproduce

---

## 🤖 About this project

SentinelMC is developed with the help of AI coding tools. Every change is reviewed and built by CI; if something breaks on your server, please open an issue.

---

## 📄 License

[MIT](LICENSE) — free to use, modify and distribute with attribution.

---

*Made with ❤️ by MarcialKT*

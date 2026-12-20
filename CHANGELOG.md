# Changelog

## 1.1.0-beta.3

### Changed
- **Choosing a ban length is now a menu.** Clicking Ban opens a screen with buttons: 10 minutes, 1 hour, 1 day, 7 days, 30 days or Permanent. Then you type the reason in chat (an example is shown). Before, the length had to be typed in front of the reason, and a plain reason became a permanent ban without warning.
- A permanent ban asks for confirmation first.
- You can no longer ban yourself.

## 1.1.0-beta.2

### Fixed
- **The plugin did not load without LuckPerms** (`NoClassDefFoundError: net/luckperms/api/node/Node`). All LuckPerms code now lives in its own class that is only loaded when LuckPerms is installed. Without LuckPerms everything works except automatic rank demotion.

## 1.1.0

### New
- **Temporary bans** (chosen from a menu since beta.3). Expired bans are lifted automatically on the next join. The audit log and player profile show when a ban ends, and the ban screen supports a new `%expires%` placeholder.
- `/sentinel <player>` opens a player's profile directly.
- `/sentinel reload` reloads `config.yml` without restarting (needs `sentinel.owner`, works from console).
- Tab completion for `/sentinel`.
- Social Spy now also catches `/whisper`, `/reply`, `/message`, `/m`, `/pm`, `/dm` and `/minecraft:` prefixed commands.

### Fixed
- **Entity purge did not remove dropped items** on Minecraft 1.20.5+ (the entity type was renamed). It also no longer deletes players' thrown tridents.
- Staff who disconnected while spectating came back stuck in spectator mode. Their gamemode is now restored on quit and on server shutdown.
- Releasing a player from Shadow Jail also unlocked their movement when they were still frozen (and the other way round).
- Player list sorted by name showed Z→A. It now shows A→Z.
- The `vanish.staff-see-staff` option in `config.yml` was ignored.
- Owner-only menus (Staff Warns, Demotion) now re-check `sentinel.owner` on every click.
- The 1.0 jar was compiled against a newer Paper API than the versions it claimed to support. It is now built against Paper 1.20.6 and supports 1.20.6 – 1.21.x.
- Database statements in the audit log were not closed.

### Project
- One build system (Gradle wrapper) instead of Gradle + Maven, compiled jars removed from the repository, MIT `LICENSE` file added.
- GitHub Actions builds every push and publishes a release with the jar for every `v*` tag.
- Unit tests for the duration parser.

## 1.0.0
- First release.

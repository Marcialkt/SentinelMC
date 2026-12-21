# Changelog

## 1.2.0-beta.1

### New
- **Minecraft 26.x support.** Tested on Paper 26.3 (build 277) with Java 25. The same jar still runs on Paper 1.20.6 – 1.21.x. Servers on 26.x need Java 25; the plugin itself stays Java 21 bytecode.
- CI also compiles the code against the Paper 26.1, 26.2 and 26.3 APIs, so a removed API breaks the build before a release. Deprecation and removal warnings are now shown when compiling.

### Fixed
- `/sentinel reload` from the server console was refused with "You need sentinel.owner to reload." The console can now always reload.

## 1.1.0

First stable release of 1.1.

### New
- **Temporary bans.** Clicking Ban opens a Ban Length menu: 10 minutes, 1 hour, 1 day, 7 days, 30 days or Permanent. Then you type the reason in chat. Permanent bans ask for confirmation first, and you can no longer ban yourself. Expired bans are lifted automatically on the next join. The audit log and player profile show when a ban ends, and the ban screen supports a new `%expires%` placeholder.
- `/sentinel <player>` opens a player's profile directly.
- `/sentinel reload` reloads `config.yml` without restarting (needs `sentinel.owner`, works from console).
- Tab completion for `/sentinel`.
- Social Spy now also catches `/whisper`, `/reply`, `/message`, `/m`, `/pm`, `/dm` and `/minecraft:` prefixed commands.

### Fixed
- **LuckPerms is now truly optional.** 1.0 could fail to load without LuckPerms (`NoClassDefFoundError`). Without LuckPerms everything works except automatic rank demotion.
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

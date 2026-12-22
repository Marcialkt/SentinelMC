# Changelog

## 1.3.0-beta.1

### New
- **Mutes**, temporary or permanent, from the Punish menu. They block chat and private message commands (`mute.blocked-commands`), work on offline players and survive restarts.
- **Player reports.** `/report <player> <reason>` alerts online staff with a clickable message, and open reports wait in the hub until someone marks them as solved.
- **Warns and punishment history.** Every ban, mute, kick, warn, freeze and jail is saved with who did it and when. Your existing bans and staff warns are imported.
- **Commands for the console and for staff who prefer typing:** `/sentinel ban|unban|mute|unmute|kick|warn|history`.
- Freeze, Shadow Jail, vanish, maintenance mode and chat lock now survive a restart.
- Protected players: owners, and anyone with `sentinel.exempt`, can only be punished by an owner or the console.
- The player list has pages, so servers with more than 45 players can reach everyone.
- Staff are told when a frozen player disconnects.

### Fixed
- **The wrong player could be punished.** With `Alex` offline and `Alexander` online, punishing `Alex` hit `Alexander`. Names must now match exactly.
- **The audit log was always empty**, because the background filled every slot.
- Staff who lost `sentinel.use` kept vanish, god mode, staff chat and social spy. They now lose them at once.
- Frozen players could still break blocks, attack, drop items, use commands, ride vehicles and escape with ender pearls. Players frozen in mid-air were kicked for flying.
- Vanished staff were given away by join and quit messages, by mobs and by picking up items.
- Ghost Mode moved the chest lid and played the sound for everyone. It now shows a view-only copy of the container.
- Leaving spectator mode left you at the target's position. You now go back to where you were.
- A forgotten "type the reason" question used your next chat message, even hours later. It now closes after 1 minute.
- Opening the profile of a name that never joined could block the server on a web lookup. It now says they never joined.
- Bans and warns made just before `/stop` could be lost.
- Demotion ignored ranks with capital letters in `rank-hierarchy`.
- Items could be lost by dragging them across a menu.

### Project
- CI now starts real Paper servers and tests the plugin with bot players (`e2e/`).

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

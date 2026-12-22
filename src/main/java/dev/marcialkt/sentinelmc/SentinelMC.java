package dev.marcialkt.sentinelmc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.*;
import org.bukkit.block.Container;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import io.papermc.paper.event.player.AsyncChatEvent;

import static dev.marcialkt.sentinelmc.Items.*;

import java.sql.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.Date;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * SentinelMC — GUI moderation suite for Paper 1.20.6-1.21.x and 26.x.
 * Author: MarcialKT · modrinth.com/plugin/sentinelmoderation
 *
 *  One command (/sentinel), entirely GUI-driven.
 *  Database work runs off the main thread (async), so the server tick is not blocked.
 *  LuckPerms is optional; staff demotion disables itself if absent.
 */
@SuppressWarnings("deprecation")
public final class SentinelMC extends JavaPlugin implements Listener, TabCompleter {

    /** Read from plugin.yml, which Gradle fills in from build.gradle. */
    private String version;

    // ── INTEGRATION ───────────────────────────────────────────────────────────
    // Never a LuckPerms type here: see RankService. null when LuckPerms is missing.
    private RankService ranks;
    private boolean lpEnabled = false;

    // ── DATABASE ──────────────────────────────────────────────────────────────
    private Connection db;
    private ModerationStore store;
    /** One thread, so writes happen in order and can be finished before the server stops. */
    private ExecutorService dbThread;

    // ── RUNTIME STATE (all thread-safe) ───────────────────────────────────────
    private final Set<UUID> frozen     = ConcurrentHashMap.newKeySet();
    private final Set<UUID> vanished   = ConcurrentHashMap.newKeySet();
    private final Set<UUID> shadowJail = ConcurrentHashMap.newKeySet();
    private final Set<UUID> ghostMode  = ConcurrentHashMap.newKeySet();
    private final Set<UUID> staffChat  = ConcurrentHashMap.newKeySet();
    private final Set<UUID> socialSpy  = ConcurrentHashMap.newKeySet();
    private final Set<UUID> godMode    = ConcurrentHashMap.newKeySet();

    private final Map<UUID, Location> frozenAt    = new ConcurrentHashMap<>();
    private final Map<UUID, GameMode> prevGM       = new ConcurrentHashMap<>();
    private final Map<UUID, Location> prevLoc      = new ConcurrentHashMap<>();
    private final Map<UUID, ModerationStore.Mute> mutes = new ConcurrentHashMap<>();
    /** Players only sentinel.owner or the console can punish. Refreshed on join and quit, so it also works offline. */
    private final Set<UUID> exempt     = ConcurrentHashMap.newKeySet();
    private final Set<UUID> silentQuit = ConcurrentHashMap.newKeySet();

    /** A reason the staff member still has to type in chat. type: ban, mute, warn, staffwarn or note. */
    private record Pending(String type, String target, long durationMs, long askedAt) {}
    private static final long PENDING_TIMEOUT_MS = 60_000;
    private final Map<UUID, Pending> pendingInput = new ConcurrentHashMap<>();

    // What each staff member is looking at (page number, and the reports on that page)
    private final Map<UUID, Integer> viewPage = new HashMap<>();
    private final Map<UUID, List<ModerationStore.Report>> viewReports = new HashMap<>();
    private final Map<UUID, Long> lastReport = new HashMap<>();

    private volatile boolean chatLocked  = false;
    private volatile boolean maintenance = false;

    private BukkitTask visualTask;

    private static final String[] PRIVATE_MSG_COMMANDS = {
            "msg", "tell", "w", "whisper", "m", "message", "r", "reply", "pm", "dm"
    };

    private static final List<String> SUBCOMMANDS = List.of("ban", "unban", "mute", "unmute", "kick", "warn", "history");
    private static final int PREV_SLOT = 0, NEXT_SLOT = 8;

    // ── CONFIG CACHE ──────────────────────────────────────────────────────────
    private List<String> rankHierarchy;
    private String  prefix;
    private int     maxWarns;
    private boolean broadcastBans, broadcastKicks, broadcastWarns;
    private String  banMessage, maintenanceMessage, kickMessage;
    private boolean staffSeeStaff;
    private Set<String> muteBlocked, freezeAllowed;

    // ── GUI TITLE CONSTANTS ───────────────────────────────────────────────────
    // §0 prefix guarantees no other plugin accidentally matches these titles.
    private static final String T_HUB       = "§0Sentinel · Hub";
    private static final String T_OPS       = "§0Sentinel · Server Ops";
    private static final String T_SELECT    = "§0Sentinel · Players: ";
    private static final String T_INTEL     = "§0Sentinel · Intel: ";
    private static final String T_PUNISH    = "§0Sentinel · Punish: ";
    private static final String T_SWPANEL   = "§0Sentinel · Staff Warns";
    private static final String T_SWPROFILE = "§0Sentinel · SW: ";
    private static final String T_RANKPICK  = "§0Sentinel · Demote: ";
    private static final String T_AUDIT     = "§0Sentinel · Audit Log";
    private static final String T_BANTIME   = "§0Sentinel · Ban Length: ";
    private static final String T_MUTETIME  = "§0Sentinel · Mute Length: ";
    private static final String T_HISTORY   = "§0Sentinel · History: ";
    private static final String T_REPORTS   = "§0Sentinel · Reports";
    private static final String T_INSPECT   = "§0Sentinel · Inspect";
    private static final String T_BANCONF   = "§0Sentinel · Confirm Ban: ";

    /** Ban and mute length buttons: inventory slot → duration text (see Durations) and label. */
    private static final int[]    TIME_SLOTS  = {10, 11, 12, 13, 14};
    private static final String[] TIME_TOKENS = {"10m", "1h", "1d", "7d", "30d"};
    private static final String[] TIME_LABELS = {"10 minutes", "1 hour", "1 day", "7 days", "30 days"};
    private static final int      PERM_SLOT = 16;

    // ══════════════════════════════════════════════════════════════════════════
    //  LIFECYCLE
    // ══════════════════════════════════════════════════════════════════════════

    @Override
    public void onEnable() {
        version = getPluginMeta().getVersion();
        saveDefaultConfig();
        loadConfigValues();

        // LuckPerms — soft depend, gracefully disabled if absent
        if (getServer().getPluginManager().getPlugin("LuckPerms") != null) {
            try {
                // Loaded by name so LuckPerms classes are only touched when the plugin exists
                ranks = (RankService) Class.forName("dev.marcialkt.sentinelmc.LuckPermsHook")
                        .getDeclaredConstructor().newInstance();
                lpEnabled = true;
                log(Level.INFO, "LuckPerms hooked successfully. Staff demotion is active.");
            } catch (Throwable ex) {
                log(Level.WARNING, "LuckPerms found but hook failed: " + ex);
            }
        } else {
            log(Level.WARNING, "LuckPerms not found. Staff rank demotion will be disabled.");
        }

        if (!setupDatabase()) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        // Players already online (plugin enabled late): treat them as if they had just joined
        for (Player p : Bukkit.getOnlinePlayers()) if (frozen.contains(p.getUniqueId()) || shadowJail.contains(p.getUniqueId()))
            frozenAt.put(p.getUniqueId(), p.getLocation());

        getServer().getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("report")).setExecutor(this);
        Objects.requireNonNull(getCommand("report")).setTabCompleter(this);
        Objects.requireNonNull(getCommand("sentinel")).setExecutor(this);
        Objects.requireNonNull(getCommand("sentinel")).setTabCompleter(this);

        startVisualEngine();
        printBanner();
    }

    @Override
    public void onDisable() {
        if (visualTask != null) visualTask.cancel();

        // Restore all vanished players before shutdown
        for (UUID u : vanished) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) Bukkit.getOnlinePlayers().forEach(a -> a.showPlayer(this, p));
        }
        // Give spectating staff their previous gamemode back
        for (UUID u : List.copyOf(prevGM.keySet())) { Player p = Bukkit.getPlayer(u); if (p != null) stopSpectating(p); }
        // Remove jail effects
        for (UUID u : shadowJail) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.removePotionEffect(PotionEffectType.BLINDNESS);
        }

        closeDatabase();
        log(Level.INFO, "SentinelMC v" + version + " disabled cleanly.");
    }

    // ── Config ────────────────────────────────────────────────────────────────

    private void loadConfigValues() {
        FileConfiguration cfg = getConfig();
        rankHierarchy      = cfg.getStringList("rank-hierarchy");
        prefix             = color(cfg.getString("prefix", "&8[&bSentinel&8] &r"));
        muteBlocked        = commandSet(cfg.getStringList("mute.blocked-commands"));
        freezeAllowed      = commandSet(cfg.getStringList("freeze.allowed-commands"));
        maxWarns           = cfg.getInt("staff-warns.max-warns", 3);
        broadcastBans      = cfg.getBoolean("broadcast.bans", true);
        broadcastKicks     = cfg.getBoolean("broadcast.kicks", true);
        broadcastWarns     = cfg.getBoolean("broadcast.staff-warns", true);
        banMessage         = cfg.getString("messages.ban-screen", "&c&l☠ YOU ARE BANNED\n&7Reason: &f%reason%");
        maintenanceMessage = cfg.getString("messages.maintenance-kick", "&b&lMaintenance\n&7We'll be back soon.");
        kickMessage        = cfg.getString("messages.kick-screen", "&cYou have been kicked by a staff member.");
        staffSeeStaff      = cfg.getBoolean("vanish.staff-see-staff", true);

        if (rankHierarchy.isEmpty()) {
            rankHierarchy = Arrays.asList("owner", "admin", "mod", "helper", "member");
            cfg.set("rank-hierarchy", rankHierarchy);
            saveConfig();
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  DATABASE — SQLite with WAL (Write-Ahead Logging)
    //  WAL allows concurrent reads while a write is in progress,
    //  keeping TPS stable even during heavy player join bursts.
    // ══════════════════════════════════════════════════════════════════════════

    private boolean setupDatabase() {
        try {
            if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
                log(Level.SEVERE, "Could not create plugin data folder.");
                return false;
            }
            String dbPath = getConfig().getString("database.file", "sentinel.db");
            db = DriverManager.getConnection("jdbc:sqlite:" + getDataFolder() + "/" + dbPath);

            try (Statement s = db.createStatement()) {
                s.execute("PRAGMA journal_mode=WAL");
                s.execute("PRAGMA synchronous=NORMAL");
                s.execute("PRAGMA cache_size=500");

                s.execute("""
                    CREATE TABLE IF NOT EXISTS players (
                        uuid       TEXT PRIMARY KEY,
                        name       TEXT NOT NULL COLLATE NOCASE,
                        ip         TEXT,
                        first_join TEXT NOT NULL,
                        last_seen  TEXT NOT NULL
                    )""");

                s.execute("""
                    CREATE TABLE IF NOT EXISTS bans (
                        uuid       TEXT PRIMARY KEY,
                        reason     TEXT NOT NULL,
                        banned_by  TEXT NOT NULL,
                        timestamp  TEXT NOT NULL
                    )""");

                s.execute("""
                    CREATE TABLE IF NOT EXISTS staff_warns (
                        id         INTEGER PRIMARY KEY AUTOINCREMENT,
                        uuid       TEXT NOT NULL,
                        reason     TEXT NOT NULL,
                        warned_by  TEXT NOT NULL,
                        timestamp  TEXT NOT NULL
                    )""");

                s.execute("""
                    CREATE TABLE IF NOT EXISTS notes (
                        uuid       TEXT PRIMARY KEY,
                        content    TEXT NOT NULL,
                        author     TEXT NOT NULL,
                        timestamp  TEXT NOT NULL
                    )""");

                // v1.1 migration: temporary bans. NULL = permanent, otherwise epoch millis.
                boolean hasExpires = false;
                try (ResultSet cols = s.executeQuery("PRAGMA table_info(bans)")) {
                    while (cols.next()) if ("expires".equalsIgnoreCase(cols.getString("name"))) hasExpires = true;
                }
                if (!hasExpires) s.execute("ALTER TABLE bans ADD COLUMN expires INTEGER");

                s.execute("CREATE INDEX IF NOT EXISTS idx_ip   ON players(ip)");
                s.execute("CREATE INDEX IF NOT EXISTS idx_name ON players(name)");
                s.execute("CREATE INDEX IF NOT EXISTS idx_sw   ON staff_warns(uuid)");
            }
            store = new ModerationStore(db);
            store.createTables();
            mutes.putAll(store.loadMutes(System.currentTimeMillis()));
            loadUuids("frozen", frozen);
            loadUuids("jailed", shadowJail);
            loadUuids("vanished", vanished);
            loadUuids("exempt", exempt);
            Set<String> server = store.loadFlags("server");
            maintenance = server.contains("maintenance");
            chatLocked  = server.contains("chat-lock");
            if (maintenance) log(Level.WARNING, "Maintenance mode is still ON from before the restart.");
            dbThread = Executors.newSingleThreadExecutor(r -> new Thread(r, "SentinelMC-Database"));
            log(Level.INFO, "SQLite (WAL) database initialized.");
            return true;
        } catch (SQLException e) {
            log(Level.SEVERE, "SQLite initialization failed: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    private void loadUuids(String kind, Set<UUID> into) throws SQLException {
        for (String id : store.loadFlags(kind)) into.add(UUID.fromString(id));
    }

    private void closeDatabase() {
        if (dbThread != null) {
            // Finish the writes that are still waiting (a ban right before /stop must not be lost)
            dbThread.shutdown();
            try {
                if (!dbThread.awaitTermination(5, TimeUnit.SECONDS)) log(Level.WARNING, "Some database writes did not finish in time.");
            } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        }
        try { if (db != null && !db.isClosed()) db.close(); }
        catch (SQLException e) { e.printStackTrace(); }
    }

    // Thread helpers
    private void async(Runnable r) {
        dbThread.execute(() -> {
            try { r.run(); }
            catch (RuntimeException ex) { getLogger().log(Level.SEVERE, "Database task failed", ex); }
        });
    }
    private void sync(Runnable r)  { if (isEnabled()) Bukkit.getScheduler().runTask(this, r); }

    private interface SqlTask { void run() throws SQLException; }
    /** Runs a database write in the background and logs it if it fails. */
    private void write(SqlTask task) {
        async(() -> {
            try { task.run(); }
            catch (SQLException ex) { getLogger().log(Level.SEVERE, "Database write failed", ex); }
        });
    }
    private void saveFlag(String kind, UUID player, boolean on) { write(() -> store.saveFlag(kind, player.toString(), on)); }
    private String now()           { return new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date()); }

    /** Returns the UUID string for a player name from the DB, or null if not found. ASYNC ONLY. */
    private String uuidOf(String name) throws SQLException {
        try (PreparedStatement ps = db.prepareStatement(
                // Two accounts can have used the same name: the most recent one is the current owner
                "SELECT uuid FROM players WHERE name=? COLLATE NOCASE ORDER BY last_seen DESC, rowid DESC LIMIT 1")) {
            ps.setString(1, name);
            ResultSet rs = ps.executeQuery();
            return rs.next() ? rs.getString("uuid") : null;
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  COMMAND ENTRY POINT — /sentinel (and aliases /sen /mod /staff)
    // ══════════════════════════════════════════════════════════════════════════

    /** The server console may always reload; players need sentinel.owner (default: false, even for ops). */
    private static boolean canReload(CommandSender sender) {
        return sender instanceof ConsoleCommandSender || sender.hasPermission("sentinel.owner");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("report")) { doReport(sender, args); return true; }

        // /sentinel reload — works from console too
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!canReload(sender)) {
                sender.sendMessage(prefix + "§cYou need sentinel.owner to reload.");
                return true;
            }
            reloadConfig();
            loadConfigValues();
            sender.sendMessage(prefix + "§aConfiguration reloaded.");
            return true;
        }
        if (args.length >= 1 && (args.length >= 2 || !(sender instanceof Player))
                && SUBCOMMANDS.contains(args[0].toLowerCase(Locale.ROOT))) {
            if (!sender.hasPermission("sentinel.use")) { noPerms(sender); return true; }
            runSubcommand(sender, args);
            return true;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage("§cThe menu only works in game. From console: sentinel <" + String.join("|", SUBCOMMANDS) + "|reload>");
            return true;
        }
        if (!p.hasPermission("sentinel.use")) { noPerms(p); return true; }

        // /sentinel <player> — jump straight to that player's dossier
        if (args.length == 1 && !prevGM.containsKey(p.getUniqueId())) {
            if (!args[0].matches("[A-Za-z0-9_.*+-]{1,20}")) {
                p.sendMessage(prefix + "§cThat is not a valid player name.");
                return true;
            }
            openDossier(p, args[0]);
            return true;
        }

        // If spectating, /sentinel exits spectator and restores previous gamemode
        if (prevGM.containsKey(p.getUniqueId())) {
            stopSpectating(p);
            p.sendMessage(prefix + "§7Exited spectator mode.");
            return true;
        }

        openHub(p);
        sfx(p, Sound.BLOCK_CHEST_OPEN);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        // null = Bukkit's own list of players, which leaves out vanished staff
        if (cmd.getName().equalsIgnoreCase("report")) return args.length == 1 ? null : List.of();
        if (args.length == 2 && SUBCOMMANDS.contains(args[0].toLowerCase(Locale.ROOT)) && sender.hasPermission("sentinel.use")) return null;
        if (args.length == 3 && (args[0].equalsIgnoreCase("ban") || args[0].equalsIgnoreCase("mute"))) {
            List<String> lengths = new ArrayList<>(List.of(TIME_TOKENS));
            lengths.add("perm");
            lengths.removeIf(t -> !t.startsWith(args[2].toLowerCase(Locale.ROOT)));
            return lengths;
        }
        if (args.length != 1) return Collections.emptyList();
        String start = args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        if (canReload(sender) && "reload".startsWith(start)) out.add("reload");
        if (sender.hasPermission("sentinel.use")) {
            for (String sub : SUBCOMMANDS) if (sub.startsWith(start)) out.add(sub);
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.getName().toLowerCase(Locale.ROOT).startsWith(start)) out.add(online.getName());
            }
        }
        return out;
    }

    /** /sentinel ban|mute|unban|unmute|kick|warn|history — for the console and for staff who prefer typing. */
    private void runSubcommand(CommandSender by, String[] args) {
        String sub = args[0].toLowerCase(Locale.ROOT);
        boolean timed = sub.equals("ban") || sub.equals("mute");
        if (args.length < (timed ? 3 : 2)) {
            by.sendMessage(prefix + "§7Usage: §f/sentinel " + sub + " <player>" + (timed ? " <10m|2h|7d|2w|perm> [reason]"
                    : sub.equals("kick") ? " [reason]" : sub.equals("warn") ? " <reason>" : ""));
            return;
        }
        String target = args[1];
        String reason = String.join(" ", Arrays.asList(args).subList(timed ? 3 : 2, args.length));
        switch (sub) {
            case "ban", "mute" -> {
                boolean perm = args[2].equalsIgnoreCase("perm") || args[2].equalsIgnoreCase("permanent");
                long ms = Durations.parse(args[2]);
                if (!perm && ms <= 0) {
                    by.sendMessage(prefix + "§c\"" + args[2] + "\" is not a length. Use for example §f10m§c, §f2h§c, §f7d §cor §fperm§c.");
                    return;
                }
                if (sub.equals("ban")) doBan(target, reason, perm ? 0 : ms, by);
                else doMute(target, reason, perm ? 0 : ms, by);
            }
            case "unban"  -> doUnban(target, by);
            case "unmute" -> doUnmute(target, by);
            case "kick"   -> {
                Player t = Bukkit.getPlayerExact(target);
                if (t == null) by.sendMessage(prefix + "§c" + target + " is not online.");
                else doKick(t, reason, by);
            }
            case "warn"   -> {
                if (reason.isBlank()) by.sendMessage(prefix + "§cWrite a reason for the warn.");
                else doWarn(target, reason, by);
            }
            case "history" -> {
                if (by instanceof Player p) { openHistory(p, target, 0); return; }
                async(() -> {
                    try {
                        String uuid = uuidOf(target);
                        if (uuid == null) { by.sendMessage(prefix + "§cPlayer not found."); return; }
                        List<ModerationStore.Entry> list = store.history(uuid, 20, 0);
                        by.sendMessage(prefix + "§7History of §f" + target + "§7: " + (list.isEmpty() ? "§aclean" : ""));
                        for (ModerationStore.Entry h : list)
                            by.sendMessage("§8" + formatTime(h.time()) + " §c" + h.type() + " §7by §f" + h.by() + "§7: §f" + h.reason());
                    } catch (SQLException e) { e.printStackTrace(); }
                });
            }
        }
    }

    /** /report <player> <reason> — for everybody. */
    private void doReport(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("§cOnly players can use /report."); return; }
        if (!getConfig().getBoolean("reports.enabled", true)) { p.sendMessage(prefix + "§cReports are turned off on this server."); return; }
        if (args.length < 2) { p.sendMessage(prefix + "§7Usage: §f/report <player> <reason>"); return; }
        if (args[0].equalsIgnoreCase(p.getName())) { p.sendMessage(prefix + "§cYou can't report yourself."); return; }
        long now = System.currentTimeMillis();
        long wait = lastReport.getOrDefault(p.getUniqueId(), 0L) + getConfig().getLong("reports.cooldown-seconds", 60) * 1000 - now;
        if (wait > 0) { p.sendMessage(prefix + "§cWait §f" + Durations.format(wait) + " §cbefore reporting again."); return; }
        lastReport.put(p.getUniqueId(), now);

        String target = args[0];
        String full = String.join(" ", Arrays.asList(args).subList(1, args.length));
        String reason = full.length() > 200 ? full.substring(0, 200) : full;
        write(() -> {
            String uuid = uuidOf(target);
            if (uuid == null) {
                sync(() -> { lastReport.remove(p.getUniqueId()); p.sendMessage(prefix + "§cThat player has never joined this server."); });
                return;
            }
            store.addReport(uuid, p.getName(), reason, now);
            sync(() -> {
                p.sendMessage(prefix + "§aReport sent. Thank you, staff will look at it.");
                Component msg = LegacyComponentSerializer.legacySection().deserialize(
                        prefix + "§e§lREPORT §8» §f" + p.getName() + " §7reported §c" + target + "§7: §f").append(Component.text(reason))
                        .clickEvent(ClickEvent.runCommand("/sentinel " + target))
                        .hoverEvent(Component.text("Click to open " + target + "'s profile"));
                for (Player staff : Bukkit.getOnlinePlayers()) if (staff.hasPermission("sentinel.use")) {
                    staff.sendMessage(msg);
                    sfx(staff, Sound.BLOCK_NOTE_BLOCK_PLING);
                }
                getLogger().info("[REPORT] " + p.getName() + " reported " + target + ": " + reason);
            });
        });
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  VISUAL ENGINE — runs every 10 ticks (0.5 s)
    //  Handles: vanish action bar, freeze particles, jail particles, god mode HP
    // ══════════════════════════════════════════════════════════════════════════

    private void startVisualEngine() {
        visualTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) if (!p.hasPermission("sentinel.use")) removeStaffModes(p);
            for (UUID u : vanished) {
                Player p = Bukkit.getPlayer(u);
                if (p != null) actionBar(p, "§b§lGHOST §8| §7Invisible to players §8| §b/sentinel §7to open hub");
            }
            for (UUID u : frozen) {
                Player p = Bukkit.getPlayer(u);
                if (p == null) continue;
                p.getWorld().spawnParticle(Particle.SNOWFLAKE, p.getLocation().add(0, 1.1, 0), 5, 0.3, 0.4, 0.3, 0.01);
                actionBar(p, "§b§l❄ FROZEN — Do not disconnect ❄");
            }
            for (UUID u : shadowJail) {
                Player p = Bukkit.getPlayer(u);
                if (p == null) continue;
                p.getWorld().spawnParticle(Particle.SMOKE, p.getLocation().add(0, 1.1, 0), 10, 0.4, 0.8, 0.4, 0.02);
                actionBar(p, "§8§l☠ SHADOW JAIL — Under staff investigation ☠");
            }
            for (UUID u : godMode) {
                Player p = Bukkit.getPlayer(u);
                if (p != null && p.getHealth() < p.getMaxHealth()) p.setHealth(p.getMaxHealth());
            }
        }, 0L, 10L);
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GUI — HUB
    // ══════════════════════════════════════════════════════════════════════════

    private void openHub(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, T_HUB);
        fill(inv, glass(Material.GRAY_STAINED_GLASS_PANE));
        stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);
        stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 45, 53);

        inv.setItem(10, item(Material.COMPASS,       "§6§l⬡ INTELLIGENCE", "§7Browse player profiles,", "§7IP lookup & alt detection.", "§8▸ Click to open"));
        inv.setItem(12, item(Material.NETHERITE_AXE, "§c§l⬡ MODERATION",   "§7Kick, ban, punish", "§7online and offline players.", "§8▸ Click to open"));
        inv.setItem(14, item(Material.COMMAND_BLOCK,  "§b§l⬡ SERVER OPS",   "§7Maintenance, chat lock,", "§7world cleanup & entity purge.", "§8▸ Click to open"));
        inv.setItem(16, item(Material.BOOK,            "§e§l⬡ AUDIT LOG",    "§7Every ban, mute, kick and warn.", "§8▸ Click to view"));

        inv.setItem(20, item(Material.BELL, "§e§l⬡ REPORTS", "§7Players reported with /report.", "§8▸ Click to view"));
        if (p.hasPermission("sentinel.owner")) {
            inv.setItem(22, item(Material.ORANGE_BANNER, "§6§l★ STAFF WARNS",
                    "§7Issue official warnings to staff.", "§7At " + maxWarns + " warns, demotion is available.",
                    "§c● Owner only", "§8▸ Click to open"));
        } else {
            inv.setItem(22, glass(Material.BLACK_STAINED_GLASS_PANE));
        }

        UUID uid = p.getUniqueId();
        inv.setItem(28, tog(Material.ENDER_EYE,        "§d§lVANISH",      vanished.contains(uid),   "§7Invisible to non-staff players."));
        inv.setItem(29, tog(Material.GHAST_SPAWN_EGG,  "§f§lGHOST MODE",  ghostMode.contains(uid),  "§7Look inside containers silently.", "§7View only: no sound, no animation."));
        inv.setItem(30, tog(Material.BEACON,            "§a§lSOCIAL SPY",  socialSpy.contains(uid),  "§7Monitor private /msg messages."));
        inv.setItem(31, tog(Material.WRITABLE_BOOK,     "§9§lSTAFF CHAT",  staffChat.contains(uid),  "§7Staff-only private chat channel."));
        inv.setItem(32, tog(Material.GOLDEN_APPLE,      "§6§lGOD MODE",    godMode.contains(uid),    "§7Personal invincibility toggle."));

        double tps = Bukkit.getTPS()[0];
        String tpsColor = tps >= 18 ? "§a" : tps >= 15 ? "§e" : "§c";
        inv.setItem(49, item(Material.PAPER, "§f§lServer Status",
                "§7Players: §a" + Bukkit.getOnlinePlayers().size() + " §7/ §f" + Bukkit.getMaxPlayers(),
                "§7TPS: " + tpsColor + String.format("%.1f", tps),
                "§7Maintenance: " + (maintenance ? "§cON" : "§aOFF"),
                "§7Chat: "        + (chatLocked  ? "§cLOCKED" : "§aOPEN"),
                "§8SentinelMC v" + version + " by MarcialKT"));

        p.openInventory(inv);
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GUI — SERVER OPS
    // ══════════════════════════════════════════════════════════════════════════

    private void openServerOps(Player p) {
        Inventory inv = Bukkit.createInventory(null, 27, T_OPS);
        fill(inv, glass(Material.GRAY_STAINED_GLASS_PANE));
        stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);

        inv.setItem(10, tog(Material.IRON_DOOR,  "§f§lMaintenance Mode",  maintenance, "§7Prevents non-staff from joining."));
        inv.setItem(12, tog(Material.PAPER,       "§f§lChat Lock",         chatLocked,  "§7Silences all non-staff players."));
        inv.setItem(14, item(Material.SUNFLOWER,  "§e§lClean World",       "§7Set time to day, clear weather."));
        inv.setItem(16, item(Material.BARRIER,    "§c§lPurge Entities",    "§7Remove dropped items, arrows, snowballs."));

        inv.setItem(22, back());
        p.openInventory(inv);
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GUI — PLAYER LIST (async DB load)
    // ══════════════════════════════════════════════════════════════════════════

    private void openPlayerList(Player admin, String mode, int page) {
        admin.sendMessage(prefix + "§7Loading player list...");
        int limit = Math.max(1, Math.min(45, getConfig().getInt("player-list.max-display", 45)));
        String sort = getConfig().getString("player-list.sort-by", "last_seen");
        // Names read best A→Z; "last seen" reads best newest first.
        String orderBy = sort.equals("name") ? "name ASC" : "last_seen DESC";

        async(() -> {
            List<String[]> rows = new ArrayList<>();
            try (PreparedStatement ps = db.prepareStatement(
                    "SELECT name, last_seen FROM players ORDER BY " + orderBy + " LIMIT ? OFFSET ?")) {
                ps.setInt(1, limit + 1); ps.setInt(2, page * limit);
                ResultSet rs = ps.executeQuery();
                while (rs.next()) rows.add(new String[]{rs.getString("name"), rs.getString("last_seen")});
            } catch (SQLException e) { e.printStackTrace(); }

            sync(() -> {
                Inventory inv = Bukkit.createInventory(null, 54, T_SELECT + mode);
                fill(inv, glass(Material.GRAY_STAINED_GLASS_PANE));
                stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);

                int slot = 9;
                for (String[] row : rows) {
                    if (slot >= 9 + limit) break;
                    String name = row[0];
                    boolean on = Bukkit.getPlayerExact(name) != null;
                    inv.setItem(slot++, skull(name,
                            (on ? "§a" : "§7") + "§l" + name,
                            "§7Status: " + (on ? "§aONLINE" : "§cOFFLINE"),
                            "§7Last seen: §f" + row[1],
                            "§8▸ Click to " + (mode.equals("Intel") ? "view profile" : "punish")));
                }
                if (rows.isEmpty()) inv.setItem(22, item(Material.BARRIER, "§cNo players registered yet."));
                inv.setItem(4, back());
                pageButtons(admin, inv, page, rows.size() > limit);
                admin.openInventory(inv);
            });
        });
    }

    private void pageButtons(Player viewer, Inventory inv, int page, boolean hasNext) {
        viewPage.put(viewer.getUniqueId(), page);
        if (page > 0) inv.setItem(PREV_SLOT, item(Material.SPECTRAL_ARROW, "§f« Previous page", "§7Page " + page));
        if (hasNext)  inv.setItem(NEXT_SLOT, item(Material.SPECTRAL_ARROW, "§fNext page »", "§7Page " + (page + 2)));
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GUI — DOSSIER / INTEL (async)
    // ══════════════════════════════════════════════════════════════════════════

    private void openDossier(Player admin, String target) {
        admin.sendMessage(prefix + "§7Fetching intel on §f" + target + "§7...");
        async(() -> {
            String ip = "Unknown", join = "—", lastSeen = "—", note = "No notes on record.";
            List<String> alts = new ArrayList<>();
            int warnCount = 0, playerWarns = 0, records = 0;
            boolean banned = false, muted = false;

            try {
                try (PreparedStatement ps = db.prepareStatement(
                        "SELECT ip, first_join, last_seen FROM players WHERE name=? COLLATE NOCASE ORDER BY last_seen DESC, rowid DESC LIMIT 1")) {
                    ps.setString(1, target);
                    ResultSet rs = ps.executeQuery();
                    if (rs.next()) {
                        ip = rs.getString("ip");
                        join = rs.getString("first_join");
                        lastSeen = rs.getString("last_seen");
                        try (PreparedStatement pa = db.prepareStatement(
                                "SELECT name FROM players WHERE ip=? AND ip!='unknown' AND name!=? COLLATE NOCASE")) {
                            pa.setString(1, ip); pa.setString(2, target);
                            ResultSet ra = pa.executeQuery();
                            while (ra.next()) alts.add(ra.getString("name"));
                        }
                    }
                }
                String uuid = uuidOf(target);
                if (uuid == null) {
                    sync(() -> admin.sendMessage(prefix + "§c" + target + " has never joined this server."));
                    return;
                }
                muted = activeMute(UUID.fromString(uuid)) != null;
                playerWarns = store.countHistory(uuid, "WARN");
                records = store.countHistory(uuid, null);
                try (PreparedStatement pw = db.prepareStatement("SELECT COUNT(*) FROM staff_warns WHERE uuid=?")) {
                    pw.setString(1, uuid); ResultSet rw = pw.executeQuery();
                    if (rw.next()) warnCount = rw.getInt(1);
                }
                try (PreparedStatement pb = db.prepareStatement("SELECT expires FROM bans WHERE uuid=?")) {
                    pb.setString(1, uuid);
                    ResultSet rb = pb.executeQuery();
                    if (rb.next()) {
                        long exp = rb.getLong("expires");
                        boolean permanent = rb.wasNull();
                        banned = permanent || exp > System.currentTimeMillis();
                    }
                }
                try (PreparedStatement pn = db.prepareStatement("SELECT content FROM notes WHERE uuid=?")) {
                    pn.setString(1, uuid); ResultSet rn = pn.executeQuery();
                    if (rn.next()) note = rn.getString("content");
                }
            } catch (SQLException e) { e.printStackTrace(); }

            final String fIp = ip, fJoin = join, fLast = lastSeen, fNote = note;
            final List<String> fAlts = new ArrayList<>(alts);
            final int fW = warnCount, fPW = playerWarns, fR = records; final boolean fB = banned, fM = muted;

            sync(() -> {
                Player t = Bukkit.getPlayerExact(target);
                Inventory inv = Bukkit.createInventory(null, 54, T_INTEL + target);
                fill(inv, glass(Material.GRAY_STAINED_GLASS_PANE));
                stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);

                inv.setItem(4, skull(target,
                        (fB ? "§4§l☠ " : "§6§l") + target,
                        "§7Status: " + (t != null ? "§aONLINE" : "§cOFFLINE"),
                        "§7Banned: " + (fB ? "§cYES" : "§aNo"),
                        "§7Muted: " + (fM ? "§cYES" : "§aNo"),
                        "§7Warns: §e" + fPW,
                        "§7Staff Warns: §e" + fW + " §7/ §c" + maxWarns));

                List<String> netLore = new ArrayList<>(Arrays.asList(
                        "§7IP Address: §f" + fIp,
                        "§7First joined: §f" + fJoin,
                        "§7Last seen: §f" + fLast, ""));
                if (fAlts.isEmpty()) netLore.add("§aNo alt accounts detected.");
                else { netLore.add("§c§lALT ACCOUNTS:"); fAlts.forEach(a -> netLore.add("  §c• " + a)); }
                inv.setItem(20, itemL(Material.MAP, "§b§l⬡ Network Analysis", netLore));

                inv.setItem(22, item(Material.BOOK, "§6§l⬡ History", "§7Entries on record: §f" + fR,
                        "§7Bans, mutes, kicks and warns.", "§8▸ Click to view"));

                inv.setItem(24, item(Material.WRITABLE_BOOK, "§e§l⬡ Staff Note",
                        "§f" + fNote, "", "§8▸ Click to set/update"));

                if (t != null) {
                    inv.setItem(28, item(Material.CHEST,       "§a§lOpen Inventory",  "§7Inspect player items live."));
                    inv.setItem(29, item(Material.ENDER_CHEST,  "§a§lOpen Enderchest", "§7Inspect enderchest live."));
                    inv.setItem(30, item(Material.COMPASS,      "§a§lTeleport To",     "§7Jump to their location."));
                    inv.setItem(31, item(Material.SPYGLASS,     "§a§lSpectate",        "§7Spectator cam on target.", "§8/sentinel to exit."));
                }

                inv.setItem(37, item(Material.NETHERITE_AXE, "§c§l⬡ Open Punish Menu", "§8▸ Click"));
                inv.setItem(40, back());
                admin.openInventory(inv);
                sfx(admin, Sound.BLOCK_ENDER_CHEST_OPEN);
            });
        });
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GUI — PUNISH MENU
    // ══════════════════════════════════════════════════════════════════════════

    private void openPunishMenu(Player admin, String target) {
        Player t = Bukkit.getPlayerExact(target);
        Inventory inv = Bukkit.createInventory(null, 54, T_PUNISH + target);
        fill(inv, glass(Material.RED_STAINED_GLASS_PANE));
        stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);

        inv.setItem(4, skull(target, "§4§l" + target,
                "§7Status: " + (t != null ? "§aONLINE" : "§cOFFLINE")));

        // Always available (works offline)
        inv.setItem(10, item(Material.RED_BANNER,  "§4§lBAN", "§7Temporary or permanent ban.",
                "§7You choose the length next.", "§8Works while offline."));
        inv.setItem(11, item(Material.MILK_BUCKET, "§a§lUNBAN",          "§7Remove from blacklist.", "§8Works while offline."));
        inv.setItem(13, item(Material.NAME_TAG,    "§6§lMUTE",  "§7Block chat and private messages.",
                "§7You choose the length next.", "§8Works while offline."));
        inv.setItem(14, item(Material.LIME_DYE,    "§a§lUNMUTE", "§7Let them talk again.", "§8Works while offline."));
        inv.setItem(16, item(Material.YELLOW_BANNER, "§e§lWARN", "§7Send a warning and save it", "§7in their history.", "§8Works while offline."));

        if (t != null) {
            boolean fr = frozen.contains(t.getUniqueId());
            boolean sj = shadowJail.contains(t.getUniqueId());

            inv.setItem(19, item(Material.TNT,                    "§c§lKICK",          "§7Boot from the server."));
            inv.setItem(20, tog(Material.PACKED_ICE,               "§b§lFREEZE",   fr,  "§7Lock all movement."));
            inv.setItem(21, tog(Material.OBSIDIAN,                 "§8§lSHADOW JAIL",sj,"§7Blindness + movement lock."));
            inv.setItem(23, item(Material.FEATHER,                 "§f§lSKY LAUNCH",   "§7Propel to the sky."));
            inv.setItem(24, item(Material.POISONOUS_POTATO,        "§4§lDRAIN HP",     "§7Set health to 0.5 HP."));
            inv.setItem(25, item(Material.LIGHTNING_ROD,           "§e§lDIVINE SMITE", "§7Real lightning — deals damage."));
            inv.setItem(28, item(Material.BLAZE_POWDER,            "§6§lIGNITE",       "§7Set on fire for 10 seconds."));
            inv.setItem(29, item(Material.WITHER_SKELETON_SKULL,   "§7§lWITHER II",    "§7Wither II for 10 seconds."));
            inv.setItem(30, item(Material.NAUTILUS_SHELL,          "§9§lNAUSEA II",    "§7Nausea II for 15 seconds."));
            inv.setItem(32, item(Material.GOLDEN_APPLE,            "§6§lHEAL",         "§7Restore to full health."));
        } else {
            inv.setItem(22, item(Material.BARRIER, "§8Online Actions Unavailable",
                    "§7Target is offline.", "§7Ban, mute and warn still work."));
        }

        inv.setItem(49, item(Material.ARROW, "§7« Back to Intel"));
        admin.openInventory(inv);
        sfx(admin, Sound.BLOCK_ANVIL_LAND);
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GUI — STAFF WARN PANEL  (sentinel.owner only)
    // ══════════════════════════════════════════════════════════════════════════

    private void openStaffWarnPanel(Player owner) {
        if (!owner.hasPermission("sentinel.owner")) { noPerms(owner); return; }
        owner.sendMessage(prefix + "§7Loading staff warn panel...");
        async(() -> {
            List<String> names = new ArrayList<>();
            try (Statement s = db.createStatement();
                 ResultSet rs = s.executeQuery("SELECT name FROM players ORDER BY last_seen DESC LIMIT 45")) {
                while (rs.next()) names.add(rs.getString("name"));
            } catch (SQLException e) { e.printStackTrace(); }
            sync(() -> {
                Inventory inv = Bukkit.createInventory(null, 54, T_SWPANEL);
                fill(inv, glass(Material.ORANGE_STAINED_GLASS_PANE));
                stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);
                int slot = 9;
                for (String name : names) {
                    if (slot >= 54) break;
                    inv.setItem(slot++, skull(name, "§f§l" + name, "§8▸ Click to manage warns"));
                }
                if (names.isEmpty()) inv.setItem(22, item(Material.LIME_DYE, "§aNo players registered yet."));
                inv.setItem(4, back());
                owner.openInventory(inv);
            });
        });
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GUI — STAFF WARN PROFILE (async)
    // ══════════════════════════════════════════════════════════════════════════

    private void openStaffWarnProfile(Player owner, String target) {
        owner.sendMessage(prefix + "§7Loading warns for §f" + target + "§7...");
        async(() -> {
            List<String[]> warns = new ArrayList<>();
            try {
                String uuid = uuidOf(target);
                if (uuid != null) {
                    try (PreparedStatement ps = db.prepareStatement(
                            "SELECT reason, warned_by, timestamp FROM staff_warns WHERE uuid=? ORDER BY id DESC LIMIT 36")) {
                        ps.setString(1, uuid);
                        ResultSet rs = ps.executeQuery();
                        while (rs.next()) warns.add(new String[]{
                                rs.getString("reason"), rs.getString("warned_by"), rs.getString("timestamp")});
                    }
                }
            } catch (SQLException e) { e.printStackTrace(); }

            final List<String[]> fW = new ArrayList<>(warns);
            sync(() -> {
                int total = fW.size();
                String status = total >= maxWarns   ? "§4§l☠ DEMOTION AVAILABLE"
                        : total == maxWarns - 1      ? "§c§l⚠ ONE WARN AWAY"
                        : total > 0                  ? "§e⚠ Warned"
                        :                              "§a✔ Clean";

                Inventory inv = Bukkit.createInventory(null, 54, T_SWPROFILE + target);
                fill(inv, glass(Material.ORANGE_STAINED_GLASS_PANE));
                stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);

                inv.setItem(4, skull(target, "§6§l" + target,
                        "§7Warns: §e" + total + " §7/ §c" + maxWarns,
                        "§7Status: " + status));

                int slot = 9;
                for (String[] w : fW) {
                    if (slot >= 45) break;
                    inv.setItem(slot++, item(Material.PAPER, "§e⚠ " + w[0],
                            "§7By: §f" + w[1], "§7Date: §f" + w[2]));
                }
                if (fW.isEmpty()) inv.setItem(22, item(Material.LIME_DYE, "§a✔ No warns on record."));

                inv.setItem(46, item(Material.ORANGE_BANNER, "§6§l+ ISSUE WARN",    "§7You will type the reason in chat.", "§8▸ Click"));
                inv.setItem(47, item(Material.GREEN_DYE,     "§a§lREMOVE LAST",     "§7Delete the most recent warn.", "§8▸ Click"));
                inv.setItem(48, item(Material.LAVA_BUCKET,   "§c§lCLEAR ALL",       "§7Delete all warns for this player.", "§8▸ Click"));
                inv.setItem(50, total >= maxWarns
                        ? item(Material.NETHERITE_AXE, "§4§l☠ EXECUTE DEMOTION",
                        "§7Select the target rank in the next screen.",
                        (lpEnabled ? "§8LuckPerms: §aActive" : "§8LuckPerms: §cNot found"),
                        "§8▸ Click")
                        : glass(Material.BLACK_STAINED_GLASS_PANE));

                inv.setItem(49, back());
                owner.openInventory(inv);
            });
        });
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GUI — RANK PICKER (demotion destination)
    // ══════════════════════════════════════════════════════════════════════════

    private void openRankPicker(Player owner, String target) {
        Inventory inv = Bukkit.createInventory(null, 27, T_RANKPICK + target);
        fill(inv, glass(Material.RED_STAINED_GLASS_PANE));
        stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);
        inv.setItem(4, skull(target, "§4§l☠ Demote: " + target,
                "§7Select the destination rank.",
                "§cThis modifies LuckPerms groups.",
                "§cThis action is hard to undo."));

        Material[] mats = {
                Material.NETHERITE_BLOCK, Material.DIAMOND_BLOCK, Material.GOLD_BLOCK,
                Material.IRON_BLOCK, Material.STONE, Material.OAK_PLANKS, Material.DIRT
        };
        int slot = 10;
        for (int i = 0; i < rankHierarchy.size() && slot < 18; i++, slot++) {
            String rank = rankHierarchy.get(i);
            inv.setItem(slot, item(i < mats.length ? mats[i] : Material.STONE,
                    "§f§l" + rank.toUpperCase(),
                    "§7Demote to: §f" + rank,
                    "§8▸ Click to confirm"));
        }
        inv.setItem(22, item(Material.ARROW, "§7« Cancel"));
        owner.openInventory(inv);
        sfx(owner, Sound.BLOCK_PORTAL_TRIGGER);
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GUI — BAN LENGTH + PERMANENT BAN CONFIRMATION
    // ══════════════════════════════════════════════════════════════════════════

    /** Length menu for "Ban" and "Mute". */
    private void openLength(Player admin, String target, boolean ban) {
        String verb = ban ? "Ban" : "Mute";
        if (target.equalsIgnoreCase(admin.getName())) {
            admin.sendMessage(prefix + "§cYou can't " + verb.toLowerCase(Locale.ROOT) + " yourself.");
            return;
        }
        Inventory inv = Bukkit.createInventory(null, 27, (ban ? T_BANTIME : T_MUTETIME) + target);
        fill(inv, glass(ban ? Material.RED_STAINED_GLASS_PANE : Material.ORANGE_STAINED_GLASS_PANE));
        stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);
        inv.setItem(4, skull(target, "§4§l" + verb + " " + target, "§7Step 1: choose how long.", "§7Step 2: type the reason in chat."));
        for (int i = 0; i < TIME_SLOTS.length; i++) {
            inv.setItem(TIME_SLOTS[i], item(Material.CLOCK, "§e§l" + TIME_LABELS[i].toUpperCase(Locale.ROOT),
                    "§7" + verb + " §f" + target + " §7for §f" + TIME_LABELS[i] + "§7.", "§8▸ Click, then type the reason"));
        }
        inv.setItem(PERM_SLOT, item(Material.BARRIER, "§4§lPERMANENT", "§7" + verb + " §f" + target + " §7forever.",
                ban ? "§cYou will be asked to confirm." : "§7Until staff unmute them.", "§8▸ Click"));
        inv.setItem(22, item(Material.ARROW, "§7« Back"));
        admin.openInventory(inv);
    }

    private void openBanConfirm(Player admin, String target) {
        Inventory inv = Bukkit.createInventory(null, 27, T_BANCONF + target);
        fill(inv, glass(Material.GRAY_STAINED_GLASS_PANE));
        inv.setItem(4, skull(target, "§4§lPermanently ban " + target + "?", "§7This ban never expires.", "§7Only an Unban removes it."));
        inv.setItem(11, item(Material.RED_CONCRETE, "§4§lYES, BAN PERMANENTLY", "§8▸ Click, then type the reason"));
        inv.setItem(15, item(Material.LIME_CONCRETE, "§a§lNO, GO BACK", "§7Choose a shorter ban instead."));
        admin.openInventory(inv);
        sfx(admin, Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GUI — AUDIT LOG, HISTORY AND REPORTS (async)
    // ══════════════════════════════════════════════════════════════════════════

    /** Punishment history of one player, or of the whole server when target is null (the audit log). */
    private void openHistory(Player admin, String target, int page) {
        async(() -> {
            List<ModerationStore.Entry> rows;
            try {
                String uuid = target == null ? null : uuidOf(target);
                if (target != null && uuid == null) { sync(() -> admin.sendMessage(prefix + "§cPlayer not found.")); return; }
                rows = store.history(uuid, 46, page * 45);
            } catch (SQLException e) { e.printStackTrace(); return; }

            sync(() -> {
                Inventory inv = Bukkit.createInventory(null, 54, target == null ? T_AUDIT : T_HISTORY + target);
                stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);
                int slot = 9;
                for (ModerationStore.Entry h : rows) {
                    if (slot >= 54) break;
                    Material icon = switch (h.type()) {
                        case "BAN"        -> Material.RED_BANNER;
                        case "MUTE"       -> Material.NAME_TAG;
                        case "WARN"       -> Material.YELLOW_BANNER;
                        case "STAFF WARN" -> Material.ORANGE_BANNER;
                        case "KICK"       -> Material.TNT;
                        case "FREEZE"     -> Material.PACKED_ICE;
                        case "JAIL"       -> Material.OBSIDIAN;
                        default           -> Material.LIME_DYE;
                    };
                    List<String> lore = new ArrayList<>();
                    if (!h.reason().isEmpty()) lore.add("§7Reason: §f" + h.reason());
                    lore.add("§7By: §f" + h.by());
                    lore.add("§7Date: §f" + formatTime(h.time()));
                    if (h.type().equals("BAN") || h.type().equals("MUTE"))
                        lore.add("§7Expires: §f" + (h.expires() == null ? "Permanent" : formatTime(h.expires())));
                    inv.setItem(slot++, itemL(icon, "§c" + h.type() + ": §f" + h.player(), lore));
                }
                if (rows.isEmpty()) inv.setItem(22, item(Material.LIME_DYE, "§a✔ Nothing on record."));
                inv.setItem(4, back());
                pageButtons(admin, inv, page, rows.size() > 45);
                admin.openInventory(inv);
            });
        });
    }

    private void openReports(Player admin, int page) {
        async(() -> {
            List<ModerationStore.Report> rows;
            try { rows = store.openReports(46, page * 45); }
            catch (SQLException e) { e.printStackTrace(); return; }
            sync(() -> {
                Inventory inv = Bukkit.createInventory(null, 54, T_REPORTS);
                stripe(inv, Material.BLACK_STAINED_GLASS_PANE, 0, 8);
                int slot = 9;
                for (ModerationStore.Report rep : rows) {
                    if (slot >= 54) break;
                    inv.setItem(slot++, item(Material.PAPER, "§c§l" + rep.target(), "§7Reason: §f" + rep.reason(),
                            "§7Reported by: §f" + rep.reporter(), "§7Date: §f" + formatTime(rep.time()),
                            "", "§8▸ Left click: open profile", "§8▸ Right click: mark as solved"));
                }
                if (rows.isEmpty()) inv.setItem(22, item(Material.LIME_DYE, "§a✔ No open reports."));
                inv.setItem(4, back());
                viewReports.put(admin.getUniqueId(), rows);
                pageButtons(admin, inv, page, rows.size() > 45);
                admin.openInventory(inv);
            });
        });
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  INVENTORY CLICK ENGINE
    // ══════════════════════════════════════════════════════════════════════════

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        String title = LegacyComponentSerializer.legacySection().serialize(e.getView().title());
        if (!title.startsWith("§0Sentinel")) return;

        // Always block clicks on the player's own bottom inventory while in our menus
        if (e.getClickedInventory() != null && e.getClickedInventory().equals(p.getInventory())) {
            e.setCancelled(true);
            return;
        }
        e.setCancelled(true);

        ItemStack cl = e.getCurrentItem();
        if (cl == null || cl.getType() == Material.AIR || !cl.hasItemMeta()) return;
        Material m = cl.getType();
        if (m.name().endsWith("_GLASS_PANE")) return; // background
        String dn = ChatColor.stripColor(cl.getItemMeta().getDisplayName());

        sfx(p, Sound.UI_BUTTON_CLICK, 0.5f, 1.2f);

        if (!p.hasPermission("sentinel.use")) { p.closeInventory(); noPerms(p); return; }

        // Page arrows (player list, history, audit log, reports)
        if (m == Material.SPECTRAL_ARROW) {
            int page = Math.max(0, viewPage.getOrDefault(p.getUniqueId(), 0) + (e.getRawSlot() == NEXT_SLOT ? 1 : -1));
            if (title.startsWith(T_SELECT))       openPlayerList(p, title.substring(T_SELECT.length()), page);
            else if (title.equals(T_AUDIT))       openHistory(p, null, page);
            else if (title.startsWith(T_HISTORY)) openHistory(p, title.substring(T_HISTORY.length()), page);
            else if (title.equals(T_REPORTS))     openReports(p, page);
            return;
        }

        // Owner-only menus: check again on every click, in case the permission was removed
        boolean ownerMenu = title.equals(T_SWPANEL) || title.startsWith(T_SWPROFILE) || title.startsWith(T_RANKPICK);
        if (ownerMenu && !p.hasPermission("sentinel.owner")) { p.closeInventory(); noPerms(p); return; }

        // ── HUB ───────────────────────────────────────────────────────────────
        if (title.equals(T_HUB)) {
            switch (m) {
                case COMPASS         -> openPlayerList(p, "Intel", 0);
                case NETHERITE_AXE   -> openPlayerList(p, "Punish", 0);
                case COMMAND_BLOCK   -> openServerOps(p);
                case BOOK            -> openHistory(p, null, 0);
                case BELL            -> openReports(p, 0);
                case ORANGE_BANNER   -> { if (p.hasPermission("sentinel.owner")) openStaffWarnPanel(p); else noPerms(p); }
                case ENDER_EYE       -> doVanish(p);
                case GHAST_SPAWN_EGG -> { togSet(ghostMode, p); openHub(p); p.sendMessage(prefix + (ghostMode.contains(p.getUniqueId()) ? "§aGhost Mode ON" : "§cGhost Mode OFF")); }
                case BEACON          -> { togSet(socialSpy, p);  openHub(p); p.sendMessage(prefix + (socialSpy.contains(p.getUniqueId())  ? "§aSocial Spy ON"  : "§cSocial Spy OFF"));  }
                case WRITABLE_BOOK   -> { togSet(staffChat, p);  openHub(p); p.sendMessage(prefix + (staffChat.contains(p.getUniqueId())  ? "§9Staff Chat ON"  : "§cStaff Chat OFF"));  }
                case GOLDEN_APPLE    -> { togSet(godMode,   p);  openHub(p); p.sendMessage(prefix + (godMode.contains(p.getUniqueId())    ? "§aGod Mode ON"   : "§cGod Mode OFF"));    }
            }
        }

        // ── SERVER OPS ────────────────────────────────────────────────────────
        else if (title.equals(T_OPS)) {
            switch (m) {
                case ARROW     -> openHub(p);
                case IRON_DOOR -> { maintenance = !maintenance; saveServerFlag("maintenance", maintenance); openServerOps(p); staffAnnounce(prefix + "Maintenance: " + (maintenance ? "§aON" : "§cOFF") + " §7— §f" + p.getName()); }
                case PAPER     -> { chatLocked  = !chatLocked;  saveServerFlag("chat-lock", chatLocked); openServerOps(p); staffAnnounce(prefix + "Chat: " + (chatLocked ? "§cLOCKED" : "§aOPEN") + " §7— §f" + p.getName()); }
                case SUNFLOWER -> { p.getWorld().setTime(1000); p.getWorld().setStorm(false); p.getWorld().setThundering(false); p.sendMessage(prefix + "§aDay set, storm cleared."); }
                case BARRIER   -> {
                    int count = 0;
                    for (Entity ent : p.getWorld().getEntities()) {
                        // Tridents are AbstractArrows too, but they belong to players: never delete them
                        boolean arrow = ent instanceof AbstractArrow && !(ent instanceof Trident);
                        if (ent instanceof Item || arrow || ent instanceof Snowball) {
                            ent.remove();
                            count++;
                        }
                    }
                    p.sendMessage(prefix + "§aRemoved §f" + count + " §aentities.");
                }
            }
        }

        // ── PLAYER LIST ───────────────────────────────────────────────────────
        else if (title.startsWith(T_SELECT)) {
            if (m == Material.ARROW)       { openHub(p); return; }
            if (m == Material.PLAYER_HEAD) {
                if (title.contains("Intel")) openDossier(p, dn);
                else openPunishMenu(p, dn);
            }
        }

        // ── INTEL / DOSSIER ───────────────────────────────────────────────────
        else if (title.startsWith(T_INTEL)) {
            String target = title.substring(T_INTEL.length());
            Player t = Bukkit.getPlayerExact(target);
            if (m == Material.ARROW)         { openPlayerList(p, "Intel", 0); return; }
            if (m == Material.NETHERITE_AXE) { openPunishMenu(p, target);  return; }
            if (m == Material.BOOK)          { openHistory(p, target, 0); return; }
            if (m == Material.MAP || m == Material.PLAYER_HEAD) return;
            if (m == Material.WRITABLE_BOOK) { requestInput(p, "note", target); p.closeInventory(); return; }
            if (t != null) {
                switch (m) {
                    case CHEST       -> { p.openInventory(t.getInventory());  p.sendMessage(prefix + "§7InvSee: §f" + t.getName()); }
                    case ENDER_CHEST -> { p.openInventory(t.getEnderChest()); p.sendMessage(prefix + "§7EnderChest: §f" + t.getName()); }
                    case COMPASS     -> { p.teleport(t.getLocation()); sfx(p, Sound.ENTITY_ENDERMAN_TELEPORT); p.sendMessage(prefix + "§7Teleported to §f" + t.getName()); }
                    case SPYGLASS    -> doSpectate(p, t);
                }
            } else p.sendMessage(prefix + "§c" + target + " is offline.");
        }

        // ── PUNISH MENU ───────────────────────────────────────────────────────
        else if (title.startsWith(T_PUNISH)) {
            String target = title.substring(T_PUNISH.length());
            Player t = Bukkit.getPlayerExact(target);
            if (m == Material.ARROW)       { openDossier(p, target); return; }
            if (m == Material.RED_BANNER)  { openLength(p, target, true); return; }
            if (m == Material.MILK_BUCKET) { doUnban(target, p); return; }
            if (m == Material.NAME_TAG)    { openLength(p, target, false); return; }
            if (m == Material.LIME_DYE)    { doUnmute(target, p); return; }
            if (m == Material.YELLOW_BANNER) { requestInput(p, "warn", target); p.closeInventory(); return; }
            if (m == Material.PLAYER_HEAD || m == Material.BARRIER) return;
            if (t == null) { p.sendMessage(prefix + "§c" + target + " went offline."); return; }
            if (m != Material.GOLDEN_APPLE && protectedFrom(t.getUniqueId(), p)) return;

            int smiteCount  = getConfig().getInt("punishments.divine-smite.strike-count", 2);
            int smiteDelay  = getConfig().getInt("punishments.divine-smite.delay-ticks", 8);
            int igniteTicks = getConfig().getInt("punishments.ignite.ticks", 200);
            int witherDur   = getConfig().getInt("punishments.wither.duration-ticks", 200);
            int witherAmp   = getConfig().getInt("punishments.wither.amplifier", 1);
            int nauseaDur   = getConfig().getInt("punishments.nausea.duration-ticks", 300);
            int nauseaAmp   = getConfig().getInt("punishments.nausea.amplifier", 1);
            double launchY  = getConfig().getDouble("punishments.sky-launch.velocity-y", 5.5);

            switch (m) {
                case TNT              -> doKick(t, "", p);
                case PACKED_ICE       -> { doFreeze(t, p);     openPunishMenu(p, target); }
                case OBSIDIAN         -> { doShadowJail(t, p); openPunishMenu(p, target); }
                case FEATHER          -> { t.setVelocity(t.getVelocity().setY(launchY)); sfx(t, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH); p.sendMessage(prefix + "§fSky Launch → §f" + t.getName()); }
                case POISONOUS_POTATO -> { t.setHealth(1.0); sfx(t, Sound.ENTITY_WARDEN_HEARTBEAT); p.sendMessage(prefix + "§4Drained HP of §f" + t.getName()); }
                case LIGHTNING_ROD    -> {
                    for (int i = 0; i < smiteCount; i++) {
                        final int fi = i;
                        Bukkit.getScheduler().runTaskLater(this, () -> { if (t.isOnline()) t.getWorld().strikeLightning(t.getLocation()); }, (long) fi * smiteDelay);
                    }
                    p.sendMessage(prefix + "§e⚡ Divine Smite on §f" + t.getName());
                }
                case BLAZE_POWDER          -> { t.setFireTicks(igniteTicks); p.sendMessage(prefix + "§6Ignited §f" + t.getName()); }
                case WITHER_SKELETON_SKULL -> { t.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, witherDur, witherAmp)); p.sendMessage(prefix + "§7Wither applied to §f" + t.getName()); }
                case NAUTILUS_SHELL        -> { t.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, nauseaDur, nauseaAmp)); p.sendMessage(prefix + "§9Nausea applied to §f" + t.getName()); }
                case GOLDEN_APPLE          -> { t.setHealth(t.getMaxHealth()); sfx(t, Sound.ENTITY_PLAYER_LEVELUP); p.sendMessage(prefix + "§aHealed §f" + t.getName()); }
            }
        }

        // ── STAFF WARN PANEL ──────────────────────────────────────────────────
        else if (title.equals(T_SWPANEL)) {
            if (m == Material.ARROW)       { openHub(p); return; }
            if (m == Material.PLAYER_HEAD) openStaffWarnProfile(p, dn);
        }

        // ── STAFF WARN PROFILE ────────────────────────────────────────────────
        else if (title.startsWith(T_SWPROFILE)) {
            String target = title.substring(T_SWPROFILE.length());
            if (m == Material.ARROW)          { openStaffWarnPanel(p); return; }
            if (m == Material.ORANGE_BANNER)  { requestInput(p, "staffwarn", target); p.closeInventory(); return; }
            if (m == Material.GREEN_DYE)      { doRemoveLastWarn(target, p); Bukkit.getScheduler().runTaskLater(this, () -> openStaffWarnProfile(p, target), 15L); return; }
            if (m == Material.LAVA_BUCKET)    { doClearAllWarns(target, p); Bukkit.getScheduler().runTaskLater(this, () -> openStaffWarnProfile(p, target), 15L); return; }
            if (m == Material.NETHERITE_AXE)  { p.closeInventory(); openRankPicker(p, target); }
        }

        // ── RANK PICKER ───────────────────────────────────────────────────────
        else if (title.startsWith(T_RANKPICK)) {
            String target = title.substring(T_RANKPICK.length());
            if (m == Material.ARROW) { openStaffWarnProfile(p, target); return; }
            for (String rank : rankHierarchy) if (rank.equalsIgnoreCase(dn.trim())) {
                executeDemotion(target, rank, p);
                p.closeInventory();
                return;
            }
        }

        // ── BAN / MUTE LENGTH ────────────────────────────────────────────────────────
        else if (title.startsWith(T_BANTIME) || title.startsWith(T_MUTETIME)) {
            boolean ban = title.startsWith(T_BANTIME);
            String target = title.substring((ban ? T_BANTIME : T_MUTETIME).length());
            int slot = e.getRawSlot();
            if (m == Material.ARROW)       { openPunishMenu(p, target); return; }
            if (slot == PERM_SLOT)     {
                if (ban) openBanConfirm(p, target);
                else { p.closeInventory(); requestTimedReason(p, "mute", target, 0, "permanent"); }
                return;
            }
            for (int i = 0; i < TIME_SLOTS.length; i++) {
                if (slot == TIME_SLOTS[i]) {
                    p.closeInventory();
                    requestTimedReason(p, ban ? "ban" : "mute", target, Durations.parse(TIME_TOKENS[i]), TIME_LABELS[i]);
                    return;
                }
            }
        }

        // ── PERMANENT BAN CONFIRMATION ────────────────────────────────────────
        else if (title.startsWith(T_BANCONF)) {
            String target = title.substring(T_BANCONF.length());
            if (m == Material.RED_CONCRETE)  { p.closeInventory(); requestTimedReason(p, "ban", target, 0, "permanent"); return; }
            if (m == Material.LIME_CONCRETE) { openLength(p, target, true); }
        }

        // ── AUDIT LOG ─────────────────────────────────────────────────────────
        else if (title.equals(T_AUDIT)) {
            if (m == Material.ARROW) openHub(p);
        }

        // ── PLAYER HISTORY ────────────────────────────────────────────────────
        else if (title.startsWith(T_HISTORY)) {
            if (m == Material.ARROW) openDossier(p, title.substring(T_HISTORY.length()));
        }

        // ── REPORTS ───────────────────────────────────────────────────────────
        else if (title.equals(T_REPORTS)) {
            if (m == Material.ARROW) { openHub(p); return; }
            List<ModerationStore.Report> shown = viewReports.getOrDefault(p.getUniqueId(), List.of());
            int index = e.getRawSlot() - 9;
            if (m != Material.PAPER || index < 0 || index >= shown.size()) return;
            ModerationStore.Report rep = shown.get(index);
            if (!e.isRightClick()) { openDossier(p, rep.target()); return; }
            write(() -> {
                boolean closed = store.closeReport(rep.id(), p.getName());
                sync(() -> {
                    p.sendMessage(prefix + (closed ? "§aReport solved." : "§7Someone else already solved it."));
                    openReports(p, 0);
                });
            });
        }
    }

    /** Dragging items across a menu is a different event from clicking, so it needs its own guard. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent e) {
        if (LegacyComponentSerializer.legacySection().serialize(e.getView().title()).startsWith("§0Sentinel")) e.setCancelled(true);
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  MODERATION LOGIC
    // ══════════════════════════════════════════════════════════════════════════

    /** Bans a player. durationMs = 0 means permanent. The length is chosen in the Ban Length menu. */
    private void doBan(String target, String reasonInput, long durationMs, CommandSender admin) {
        if (target.equalsIgnoreCase(admin.getName())) {
            admin.sendMessage(prefix + "§cYou can't ban yourself.");
            return;
        }
        String reason = reasonInput.trim();
        if (reason.isEmpty()) reason = "No reason given";
        final String fReason = reason;
        final Long expires = durationMs > 0 ? System.currentTimeMillis() + durationMs : null;
        final String until = expires == null ? "Permanent" : formatTime(expires);

        async(() -> {
            try {
                String uuid = uuidOf(target);
                if (uuid == null) { sync(() -> admin.sendMessage(prefix + "§cPlayer not found in the database. They must have joined at least once.")); return; }
                if (protectedFrom(UUID.fromString(uuid), admin)) return;
                try (PreparedStatement ps = db.prepareStatement(
                        "INSERT OR REPLACE INTO bans (uuid,reason,banned_by,timestamp,expires) VALUES (?,?,?,?,?)")) {
                    ps.setString(1, uuid); ps.setString(2, fReason);
                    ps.setString(3, admin.getName()); ps.setString(4, now());
                    if (expires == null) ps.setNull(5, Types.INTEGER); else ps.setLong(5, expires);
                    ps.executeUpdate();
                }
                store.addHistory(uuid, "BAN", fReason, admin.getName(), System.currentTimeMillis(), expires);
                sync(() -> {
                    Player t = Bukkit.getPlayer(UUID.fromString(uuid));
                    String screen = color(banMessage.replace("%reason%", fReason)
                            .replace("%player%", target).replace("%expires%", until));
                    if (t != null) t.kickPlayer(screen);
                    if (broadcastBans) staffAnnounce(prefix + "§c§lBAN §8» §f" + target + " §7by §f" + admin.getName()
                            + "§7 — " + fReason + " §8(" + until + ")");
                    admin.sendMessage(prefix + "§c§lBANNED: §f" + target + " §8(" + until + ")");
                    sfx(admin, Sound.ENTITY_WITHER_SPAWN);
                });
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    private void doUnban(String target, CommandSender admin) {
        async(() -> {
            try {
                String uuid = uuidOf(target);
                if (uuid == null) { sync(() -> admin.sendMessage(prefix + "§cPlayer not found.")); return; }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM bans WHERE uuid=?")) {
                    ps.setString(1, uuid); int rows = ps.executeUpdate();
                    if (rows > 0) store.addHistory(uuid, "UNBAN", "", admin.getName(), System.currentTimeMillis(), null);
                    sync(() -> {
                        if (rows > 0) { admin.sendMessage(prefix + "§a§lUNBANNED: §f" + target); staffAnnounce(prefix + "§a" + target + " §7unbanned by §f" + admin.getName()); }
                        else admin.sendMessage(prefix + "§c" + target + " is not banned.");
                    });
                }
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    /** durationMs = 0 means permanent. */
    private void doMute(String target, String reasonInput, long durationMs, CommandSender admin) {
        if (target.equalsIgnoreCase(admin.getName())) { admin.sendMessage(prefix + "§cYou can't mute yourself."); return; }
        String reason = reasonInput.isBlank() ? "No reason given" : reasonInput.trim();
        write(() -> {
            String id = uuidOf(target);
            if (id == null) { sync(() -> admin.sendMessage(prefix + "§cPlayer not found. They must have joined at least once.")); return; }
            UUID uuid = UUID.fromString(id);
            if (protectedFrom(uuid, admin)) return;
            long now = System.currentTimeMillis();
            Long expires = durationMs > 0 ? now + durationMs : null;
            ModerationStore.Mute mute = new ModerationStore.Mute(reason, admin.getName(), expires);
            store.saveMute(uuid, mute);
            store.addHistory(id, "MUTE", reason, admin.getName(), now, expires);
            mutes.put(uuid, mute);
            sync(() -> {
                String length = durationMs > 0 ? Durations.format(durationMs) : "Permanent";
                Player t = Bukkit.getPlayer(uuid);
                if (t != null) t.sendMessage(muteText(mute));
                if (getConfig().getBoolean("broadcast.mutes", true))
                    staffAnnounce(prefix + "§6§lMUTE §8» §f" + target + " §7by §f" + admin.getName() + "§7 — " + reason + " §8(" + length + ")");
                admin.sendMessage(prefix + "§6Muted §f" + target + " §8(" + length + ")");
            });
        });
    }

    private void doUnmute(String target, CommandSender admin) {
        write(() -> {
            String id = uuidOf(target);
            if (id == null) { sync(() -> admin.sendMessage(prefix + "§cPlayer not found.")); return; }
            UUID uuid = UUID.fromString(id);
            boolean was = activeMute(uuid) != null;
            mutes.remove(uuid);
            store.deleteMute(uuid);
            if (was) store.addHistory(id, "UNMUTE", "", admin.getName(), System.currentTimeMillis(), null);
            sync(() -> {
                admin.sendMessage(prefix + (was ? "§aUnmuted §f" + target : "§c" + target + " is not muted."));
                Player t = Bukkit.getPlayer(uuid);
                if (was && t != null) t.sendMessage(prefix + "§aYou can talk again.");
            });
        });
    }

    /** The player's mute, or null if they are not muted (or it already ended). */
    private ModerationStore.Mute activeMute(UUID player) {
        ModerationStore.Mute m = mutes.get(player);
        if (m == null || m.active(System.currentTimeMillis())) return m;
        mutes.remove(player, m); // the database row is deleted on the next start
        return null;
    }

    private String muteText(ModerationStore.Mute m) {
        String left = m.expires() == null ? "Permanent" : Durations.format(m.expires() - System.currentTimeMillis());
        return prefix + color(getConfig().getString("messages.muted", "&cYou are muted. &7Reason: &f%reason% &7Time left: &f%expires%")
                .replace("%expires%", left)).replace("%reason%", m.reason());
    }

    private void doKick(Player t, String reason, CommandSender by) {
        if (protectedFrom(t.getUniqueId(), by)) return;
        history(t.getUniqueId(), "KICK", reason, by);
        t.kickPlayer(color(kickMessage) + (reason.isBlank() ? "" : "\n§7Reason: §f" + reason));
        by.sendMessage(prefix + "§cKicked §f" + t.getName());
        if (broadcastKicks) staffAnnounce(prefix + "§c" + by.getName() + " §7kicked §c" + t.getName() + (reason.isBlank() ? "" : "§7 — " + reason));
        sfx(by, Sound.ENTITY_TNT_PRIMED);
    }

    private void doWarn(String target, String reason, CommandSender by) {
        write(() -> {
            String id = uuidOf(target);
            if (id == null) { sync(() -> by.sendMessage(prefix + "§cPlayer not found.")); return; }
            if (protectedFrom(UUID.fromString(id), by)) return;
            store.addHistory(id, "WARN", reason, by.getName(), System.currentTimeMillis(), null);
            int total = store.countHistory(id, "WARN");
            sync(() -> {
                Player t = Bukkit.getPlayer(UUID.fromString(id));
                if (t != null) {
                    t.sendMessage(prefix + "§e§l⚠ You have been warned by staff. §7Reason: §f" + reason);
                    sfx(t, Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 0.3f);
                }
                by.sendMessage(prefix + "§eWarned §f" + target + " §7(warn #" + total + ")"
                        + (t == null ? " §7They are offline, so they did not see it." : ""));
                if (getConfig().getBoolean("broadcast.warns", true))
                    staffAnnounce(prefix + "§e§lWARN §8» §f" + target + " §7by §f" + by.getName() + "§7 — " + reason);
            });
        });
    }

    private void history(UUID player, String type, String reason, CommandSender by) {
        String name = by.getName();
        long time = System.currentTimeMillis();
        write(() -> store.addHistory(player.toString(), type, reason, name, time, null));
    }

    /** True (and tells the sender) when the target is protected and the sender is not an owner or the console. */
    private boolean protectedFrom(UUID target, CommandSender by) {
        Player online = Bukkit.getPlayer(target);
        boolean isProtected = online != null ? isExempt(online) : exempt.contains(target);
        if (!isProtected || !(by instanceof Player p) || p.hasPermission("sentinel.owner")) return false;
        by.sendMessage(prefix + "§cYou can't punish that player: they are protected.");
        return true;
    }

    /** Saves whether the player is protected, because permissions can't be read while they are offline. */
    private void rememberExempt(Player p) {
        boolean now = isExempt(p);
        if (now ? exempt.add(p.getUniqueId()) : exempt.remove(p.getUniqueId())) saveFlag("exempt", p.getUniqueId(), now);
    }

    private boolean isExempt(Player p) { return p.hasPermission("sentinel.exempt") || p.hasPermission("sentinel.owner"); }

    private void doFreeze(Player t, Player admin) {
        if (frozen.remove(t.getUniqueId())) {
            saveFlag("frozen", t.getUniqueId(), false);
            history(t.getUniqueId(), "UNFREEZE", "", admin);
            // Only release the position lock if the player is not also in Shadow Jail
            if (!shadowJail.contains(t.getUniqueId())) frozenAt.remove(t.getUniqueId());
            t.sendMessage(prefix + "§aYou have been unfrozen.");
            admin.sendMessage(prefix + "§aUnfrozen: §f" + t.getName());
            sfx(t, Sound.BLOCK_GLASS_BREAK);
        } else {
            frozen.add(t.getUniqueId());
            saveFlag("frozen", t.getUniqueId(), true);
            history(t.getUniqueId(), "FREEZE", "", admin);
            t.leaveVehicle();
            frozenAt.put(t.getUniqueId(), t.getLocation().clone());
            t.sendMessage(prefix + "§b§lYou have been frozen by staff. Do not disconnect.");
            admin.sendMessage(prefix + "§bFrozen: §f" + t.getName());
            if (getConfig().getBoolean("broadcast.freeze", true))
                staffAnnounce(prefix + "§b" + t.getName() + " §7frozen by §f" + admin.getName());
            sfx(t, Sound.ENTITY_ELDER_GUARDIAN_CURSE);
        }
    }

    private void doShadowJail(Player t, Player admin) {
        if (shadowJail.remove(t.getUniqueId())) {
            saveFlag("jailed", t.getUniqueId(), false);
            history(t.getUniqueId(), "UNJAIL", "", admin);
            // Only release the position lock if the player is not also frozen
            if (!frozen.contains(t.getUniqueId())) frozenAt.remove(t.getUniqueId());
            t.removePotionEffect(PotionEffectType.BLINDNESS);
            t.sendMessage(prefix + "§aYou have been released from Shadow Jail.");
            admin.sendMessage(prefix + "§aShadow Jail OFF: §f" + t.getName());
        } else {
            shadowJail.add(t.getUniqueId());
            saveFlag("jailed", t.getUniqueId(), true);
            history(t.getUniqueId(), "JAIL", "", admin);
            t.leaveVehicle();
            frozenAt.put(t.getUniqueId(), t.getLocation().clone());
            t.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 999999, 1, false, false));
            t.sendMessage(prefix + "§8§lYou are in Shadow Jail — under staff investigation.");
            admin.sendMessage(prefix + "§8Shadow Jail ON: §f" + t.getName());
            if (getConfig().getBoolean("broadcast.shadow-jail", true))
                staffAnnounce(prefix + "§8" + t.getName() + " §7shadow jailed by §f" + admin.getName());
        }
    }

    private void doVanish(Player p) {
        if (vanished.remove(p.getUniqueId())) {
            saveFlag("vanished", p.getUniqueId(), false);
            Bukkit.getOnlinePlayers().forEach(a -> a.showPlayer(this, p));
            p.sendMessage(prefix + "§cVanish OFF — You are now visible.");
        } else {
            vanished.add(p.getUniqueId());
            saveFlag("vanished", p.getUniqueId(), true);
            Bukkit.getOnlinePlayers().forEach(a -> {
                if (a != p && !canSeeVanished(a)) a.hidePlayer(this, p);
            });
            p.sendMessage(prefix + "§aVanish ON — You are now invisible.");
        }
        sfx(p, Sound.ENTITY_ENDERMAN_TELEPORT);
        openHub(p);
    }

    private void doSpectate(Player admin, Player target) {
        if (admin.equals(target)) { admin.sendMessage(prefix + "§cYou can't spectate yourself."); return; }
        // Already spectating someone else: keep the original gamemode and place
        if (prevGM.putIfAbsent(admin.getUniqueId(), admin.getGameMode()) == null) prevLoc.put(admin.getUniqueId(), admin.getLocation());
        admin.setGameMode(GameMode.SPECTATOR);
        admin.teleport(target);
        admin.sendMessage(prefix + "§7Spectating §f" + target.getName() + "§7. Use §f/sentinel §7to exit.");
    }

    /** Puts the staff member back where they were, with the gamemode they had. */
    private void stopSpectating(Player p) {
        GameMode gm = prevGM.remove(p.getUniqueId());
        Location back = prevLoc.remove(p.getUniqueId());
        if (back != null) p.teleport(back);
        if (gm != null) p.setGameMode(gm);
    }

    /** Someone who lost sentinel.use must not keep vanish, god mode, social spy, etc. */
    private void removeStaffModes(Player p) {
        UUID uid = p.getUniqueId();
        ghostMode.remove(uid); staffChat.remove(uid); socialSpy.remove(uid); godMode.remove(uid); pendingInput.remove(uid);
        if (vanished.remove(uid)) {
            saveFlag("vanished", uid, false);
            Bukkit.getOnlinePlayers().forEach(a -> a.showPlayer(this, p));
        }
        if (prevGM.containsKey(uid)) stopSpectating(p);
    }

    private void saveServerFlag(String id, boolean on) { write(() -> store.saveFlag("server", id, on)); }

    private void doAddStaffWarn(String target, String reason, Player owner) {
        async(() -> {
            try {
                String uuid = uuidOf(target);
                if (uuid == null) { sync(() -> owner.sendMessage(prefix + "§cPlayer not found.")); return; }

                try (PreparedStatement ps = db.prepareStatement(
                        "INSERT INTO staff_warns (uuid,reason,warned_by,timestamp) VALUES (?,?,?,?)")) {
                    ps.setString(1, uuid); ps.setString(2, reason);
                    ps.setString(3, owner.getName()); ps.setString(4, now());
                    ps.executeUpdate();
                }

                store.addHistory(uuid, "STAFF WARN", reason, owner.getName(), System.currentTimeMillis(), null);

                int total;
                try (PreparedStatement pc = db.prepareStatement("SELECT COUNT(*) FROM staff_warns WHERE uuid=?")) {
                    pc.setString(1, uuid); ResultSet rc = pc.executeQuery();
                    total = rc.next() ? rc.getInt(1) : 0;
                }
                final int ft = total;

                sync(() -> {
                    Player t = Bukkit.getPlayerExact(target);
                    if (t != null) {
                        t.sendMessage(""); t.sendMessage("§e§l⚠ OFFICIAL STAFF WARNING ⚠");
                        t.sendMessage("§7Issued by: §f" + owner.getName());
                        t.sendMessage("§7Reason: §f" + reason);
                        t.sendMessage("§7Warns: §e" + ft + " §7/ §c" + maxWarns);
                        if (ft >= maxWarns) t.sendMessage("§c§l⚠ You have reached the warn limit. A demotion may follow.");
                        t.sendMessage(""); sfx(t, Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 0.3f);
                    }
                    if (broadcastWarns)
                        staffAnnounce(prefix + "§6§lSTAFF WARN §8» §f" + target +
                                " §7warn §e#" + ft + " §7by §f" + owner.getName() +
                                "§7 — " + reason + (ft >= maxWarns ? " §c— DEMOTION AVAILABLE" : ""));
                    owner.sendMessage(prefix + "§6Warn issued to §f" + target + "§6. Total: §e" + ft + "§6/§c" + maxWarns);
                    if (ft >= maxWarns) Bukkit.getScheduler().runTaskLater(this, () -> openRankPicker(owner, target), 20L);
                });
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    private void doRemoveLastWarn(String target, Player owner) {
        async(() -> {
            try {
                String uuid = uuidOf(target);
                if (uuid == null) { sync(() -> owner.sendMessage(prefix + "§cPlayer not found.")); return; }
                try (PreparedStatement ps = db.prepareStatement(
                        "DELETE FROM staff_warns WHERE id=(SELECT MAX(id) FROM staff_warns WHERE uuid=?)")) {
                    ps.setString(1, uuid); int rows = ps.executeUpdate();
                    sync(() -> owner.sendMessage(prefix + (rows > 0 ? "§aRemoved last warn from §f" + target : "§c" + target + " has no warns.")));
                }
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    private void doClearAllWarns(String target, Player owner) {
        async(() -> {
            try {
                String uuid = uuidOf(target);
                if (uuid == null) { sync(() -> owner.sendMessage(prefix + "§cPlayer not found.")); return; }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM staff_warns WHERE uuid=?")) {
                    ps.setString(1, uuid); int rows = ps.executeUpdate();
                    sync(() -> owner.sendMessage(prefix + "§aCleared §f" + rows + " §awarns from §f" + target));
                }
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    private void doSetNote(String target, String note, Player admin) {
        async(() -> {
            try {
                String uuid = uuidOf(target);
                if (uuid == null) { sync(() -> admin.sendMessage(prefix + "§cPlayer not found.")); return; }
                try (PreparedStatement ps = db.prepareStatement(
                        "INSERT INTO notes (uuid,content,author,timestamp) VALUES (?,?,?,?) " +
                                "ON CONFLICT(uuid) DO UPDATE SET content=excluded.content, author=excluded.author, timestamp=excluded.timestamp")) {
                    ps.setString(1, uuid); ps.setString(2, note);
                    ps.setString(3, admin.getName()); ps.setString(4, now());
                    ps.executeUpdate();
                }
                sync(() -> admin.sendMessage(prefix + "§aNote saved for §f" + target));
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  LUCKPERMS DEMOTION
    // ══════════════════════════════════════════════════════════════════════════

    private void executeDemotion(String targetName, String newRank, Player owner) {
        if (!lpEnabled || ranks == null) {
            owner.sendMessage(prefix + "§cLuckPerms is not installed. Please change the rank manually with /lp.");
            return;
        }
        async(() -> {
            try {
                String uuidStr = uuidOf(targetName);
                if (uuidStr == null) { sync(() -> owner.sendMessage(prefix + "§cPlayer not found in database.")); return; }
                UUID targetUuid = UUID.fromString(uuidStr);

                ranks.setRank(targetUuid, newRank, List.copyOf(rankHierarchy)).whenComplete((ok, err) -> {
                    if (err != null || !Boolean.TRUE.equals(ok)) {
                        if (err != null) log(Level.WARNING, "Demotion failed: " + err);
                        sync(() -> owner.sendMessage(prefix + "§cFailed to update the LuckPerms user."));
                        return;
                    }
                    sync(() -> {
                        Player t = Bukkit.getPlayer(targetUuid);
                        if (t != null) {
                            t.sendMessage(""); t.sendMessage("§c§l⚠ YOU HAVE BEEN DEMOTED ⚠");
                            t.sendMessage("§7New rank: §f" + newRank.toUpperCase());
                            t.sendMessage("§7Reason: Accumulated §e" + maxWarns + " §7staff warns.");
                            t.sendMessage(""); sfx(t, Sound.ENTITY_WITHER_DEATH);
                        }
                        if (getConfig().getBoolean("broadcast.demotions", true))
                            staffAnnounce(prefix + "§c§lDEMOTION §8» §f" + targetName +
                                    " §7demoted to §f" + newRank.toUpperCase() +
                                    " §7by §f" + owner.getName());
                        owner.sendMessage(prefix + "§aDemotion applied: §f" + targetName + " §a→ §f" + newRank.toUpperCase());
                        sfx(owner, Sound.UI_TOAST_CHALLENGE_COMPLETE);

                        // Auto-clear warns after demotion (configurable)
                        if (getConfig().getBoolean("staff-warns.clear-after-demotion", true)) {
                            async(() -> {
                                try {
                                    String u = uuidOf(targetName);
                                    if (u != null) {
                                        try (PreparedStatement ps = db.prepareStatement("DELETE FROM staff_warns WHERE uuid=?")) {
                                            ps.setString(1, u); ps.executeUpdate();
                                        }
                                    }
                                } catch (SQLException ex) { ex.printStackTrace(); }
                            });
                        }
                    });
                });
            } catch (SQLException e) { e.printStackTrace(); }
        });
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  CHAT INPUT (reason prompts via chat)
    // ══════════════════════════════════════════════════════════════════════════

    private void requestInput(Player p, String type, String target) {
        pendingInput.put(p.getUniqueId(), new Pending(type, target, 0, System.currentTimeMillis()));
        p.sendMessage(prefix + switch (type) {
            case "staffwarn" -> "§6Type the §lstaff warn reason §6for §f" + target + "§6. Type §fcancel §6to abort.";
            case "warn"      -> "§eType the §lwarn reason §efor §f" + target + "§e. Type §fcancel §eto abort.";
            case "note"      -> "§7Type the §lstaff note §7for §f" + target + "§7. Type §fcancel §7to abort.";
            default          -> "§7Enter text or type §fcancel§7:";
        });
    }

    private void requestTimedReason(Player p, String type, String target, long durationMs, String label) {
        pendingInput.put(p.getUniqueId(), new Pending(type, target, durationMs, System.currentTimeMillis()));
        p.sendMessage(prefix + (type.equals("ban") ? "§cBanning §f" : "§cMuting §f") + target + "§c. Length: §f" + label + "§c.");
        p.sendMessage(prefix + "§7Now type the §creason §7in chat, for example: §fGriefing at spawn");
        p.sendMessage(prefix + "§7Type §fcancel §7to stop. This question closes after 1 minute.");
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  EVENTS
    // ══════════════════════════════════════════════════════════════════════════

    // LOWEST = before other plugins, so a ban reason or a muted message is not copied by chat bridges first
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        String msg = PlainTextComponentSerializer.plainText().serialize(e.message());

        // Pending reason input (ban/staffwarn/note)
        Pending ask = pendingInput.remove(p.getUniqueId());
        if (ask != null) {
            e.setCancelled(true);
            if (System.currentTimeMillis() - ask.askedAt() > PENDING_TIMEOUT_MS) {
                p.sendMessage(prefix + "§7You took over a minute, so the " + ask.type() + " for §f" + ask.target()
                        + " §7was cancelled. Your message was not sent.");
                return;
            }
            if (msg.trim().equalsIgnoreCase("cancel")) { p.sendMessage(prefix + "§7Action cancelled."); return; }
            if (!p.hasPermission(ask.type().equals("staffwarn") ? "sentinel.owner" : "sentinel.use")) { noPerms(p); return; }
            switch (ask.type()) {
                case "ban"       -> doBan(ask.target(), msg, ask.durationMs(), p);
                case "mute"      -> doMute(ask.target(), msg, ask.durationMs(), p);
                case "warn"      -> doWarn(ask.target(), msg, p);
                case "staffwarn" -> doAddStaffWarn(ask.target(), msg, p);
                case "note"      -> doSetNote(ask.target(), msg, p);
            }
            return;
        }

        ModerationStore.Mute mute = activeMute(p.getUniqueId());
        if (mute != null) {
            e.setCancelled(true);
            p.sendMessage(muteText(mute));
            return;
        }

        // Staff chat channel
        if (staffChat.contains(p.getUniqueId())) {
            e.setCancelled(true);
            String fmt = "§9§l[STAFF] §f" + p.getName() + " §8» §7" + msg;
            Bukkit.getOnlinePlayers().stream()
                    .filter(u -> u.hasPermission("sentinel.use"))
                    .forEach(u -> u.sendMessage(fmt));
            getLogger().info("[STAFF] " + p.getName() + ": " + msg);
            return;
        }

        // Chat lock
        if (chatLocked && !p.hasPermission("sentinel.use")) {
            e.setCancelled(true);
            p.sendMessage(prefix + "§cChat is currently locked by staff.");
        }
    }

    /** "/Essentials:MSG Bob hi" → "msg" */
    static String commandName(String message) {
        String name = message.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        if (name.startsWith("/")) name = name.substring(1);
        return name.substring(name.indexOf(':') + 1);
    }

    private static Set<String> commandSet(List<String> names) {
        Set<String> out = new HashSet<>();
        for (String n : names) out.add(commandName(n));
        return out;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onRestrictedCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        String name = commandName(e.getMessage());
        ModerationStore.Mute mute = activeMute(p.getUniqueId());
        if (mute != null && muteBlocked.contains(name)) {
            e.setCancelled(true);
            p.sendMessage(muteText(mute));
        } else if (isLocked(p) && !freezeAllowed.contains(name)) {
            e.setCancelled(true);
            p.sendMessage(prefix + "§cYou can't use that command while you are frozen.");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPrivateMsg(PlayerCommandPreprocessEvent e) {
        if (!e.getMessage().contains(" ") || !List.of(PRIVATE_MSG_COMMANDS).contains(commandName(e.getMessage()))) return;
        String spied = "§d§l[SocialSpy] §8" + e.getPlayer().getName() + " §7» §f" + e.getMessage();
        Bukkit.getOnlinePlayers().stream()
                .filter(a -> socialSpy.contains(a.getUniqueId()) && !a.equals(e.getPlayer()))
                .forEach(a -> a.sendMessage(spied));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        Location from = e.getFrom(), to = e.getTo();
        // Skip head-rotation-only movements
        if (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ()) return;

        if (!isLocked(p)) return;
        Location lock = frozenAt.computeIfAbsent(p.getUniqueId(), u -> from.clone());
        // Let them fall: holding someone in mid-air makes the server kick them for flying
        if (to.getY() < lock.getY()) lock.setY(to.getY());
        if (to.getX() == lock.getX() && to.getZ() == lock.getZ() && to.getY() == lock.getY()) return;
        Location stay = lock.clone();
        // Allow camera rotation, lock position
        if (getConfig().getBoolean("freeze.allow-camera-rotation", true)) {
            stay.setYaw(to.getYaw()); stay.setPitch(to.getPitch());
        }
        e.setTo(stay);
    }

    // ── Things a frozen or jailed player can't do ─────────────────────────────

    private boolean isLocked(Entity e) {
        return e instanceof Player p && (frozen.contains(p.getUniqueId()) || shadowJail.contains(p.getUniqueId()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLockedTeleport(PlayerTeleportEvent e) {
        if (!isLocked(e.getPlayer()) || e.getTo() == null) return;
        switch (e.getCause().name()) { // by name: some causes were renamed between versions
            case "ENDER_PEARL", "CHORUS_FRUIT", "CONSUMABLE_EFFECT", "NETHER_PORTAL", "END_PORTAL", "END_GATEWAY" -> e.setCancelled(true);
            default -> frozenAt.put(e.getPlayer().getUniqueId(), e.getTo().clone()); // moved by staff or a plugin: hold them there
        }
    }

    @EventHandler
    public void onLockedRespawn(PlayerRespawnEvent e) {
        if (isLocked(e.getPlayer())) frozenAt.put(e.getPlayer().getUniqueId(), e.getRespawnLocation().clone());
    }

    @EventHandler(ignoreCancelled = true)
    public void onLockedBreak(BlockBreakEvent e)     { if (isLocked(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true)
    public void onLockedPlace(BlockPlaceEvent e)     { if (isLocked(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true)
    public void onLockedDrop(PlayerDropItemEvent e)  { if (isLocked(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true)
    public void onLockedVehicle(VehicleEnterEvent e) { if (isLocked(e.getEntered())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true)
    public void onLockedAttack(EntityDamageByEntityEvent e) { if (isLocked(e.getDamager())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.LOW)
    public void onLockedInteract(PlayerInteractEvent e) { if (isLocked(e.getPlayer())) e.setCancelled(true); }

    // ── Things that would give away vanished staff ────────────────────────────

    @EventHandler(ignoreCancelled = true)
    public void onVanishedPickup(EntityPickupItemEvent e) { if (vanished.contains(e.getEntity().getUniqueId())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true)
    public void onVanishedTarget(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() != null && vanished.contains(e.getTarget().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && godMode.contains(p.getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        try (PreparedStatement ps = db.prepareStatement("SELECT reason, expires FROM bans WHERE uuid=?")) {
            ps.setString(1, e.getUniqueId().toString());
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                String reason = rs.getString("reason");
                long exp = rs.getLong("expires");
                boolean permanent = rs.wasNull();
                if (!permanent && exp <= System.currentTimeMillis()) {
                    // Temporary ban is over: remove it and let the player in
                    try (PreparedStatement del = db.prepareStatement("DELETE FROM bans WHERE uuid=?")) {
                        del.setString(1, e.getUniqueId().toString());
                        del.executeUpdate();
                    }
                    return;
                }
                String screen = color(banMessage
                        .replace("%reason%", reason)
                        .replace("%player%", e.getName())
                        .replace("%expires%", permanent ? "Never" : formatTime(exp)));
                e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, screen);
            }
        } catch (SQLException ex) { ex.printStackTrace(); }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();

        if (maintenance && !p.hasPermission("sentinel.use")) {
            silentQuit.add(p.getUniqueId());
            e.joinMessage(null);
            p.kickPlayer(color(maintenanceMessage));
            return;
        }

        if (!p.hasPermission("sentinel.use")) removeStaffModes(p);
        rememberExempt(p);

        // Re-apply vanish
        if (vanished.contains(p.getUniqueId())) {
            e.joinMessage(null);
            Bukkit.getOnlinePlayers().forEach(a -> { if (a != p && !canSeeVanished(a)) a.hidePlayer(this, p); });
            p.sendMessage(prefix + "§7You joined silently: you are still vanished.");
        }
        // Hide vanished staff from this player
        if (!canSeeVanished(p)) {
            vanished.forEach(v -> { Player vp = Bukkit.getPlayer(v); if (vp != null && vp != p) p.hidePlayer(this, vp); });
        }
        // Re-apply freeze
        if (frozen.contains(p.getUniqueId())) {
            frozenAt.put(p.getUniqueId(), p.getLocation().clone());
            p.sendMessage(prefix + color(getConfig().getString("messages.frozen-login", "&bYou are still frozen. Please wait for a staff member.")));
        }
        // Re-apply shadow jail
        if (shadowJail.contains(p.getUniqueId())) {
            frozenAt.put(p.getUniqueId(), p.getLocation().clone());
            p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 999999, 1, false, false));
            p.sendMessage(prefix + color(getConfig().getString("messages.shadow-jail-login", "&8You are still under staff investigation.")));
        }

        if (p.hasPermission("sentinel.use")) write(() -> {
            int open = store.countOpenReports();
            if (open > 0) sync(() -> p.sendMessage(prefix + "§eOpen reports: §f" + open + "§e. See them in §f/sentinel§e."));
        });

        // Upsert player data (async)
        String ip = p.getAddress() != null ? p.getAddress().getAddress().getHostAddress() : "unknown";
        async(() -> {
            try (PreparedStatement ps = db.prepareStatement(
                    "INSERT INTO players (uuid,name,ip,first_join,last_seen) VALUES (?,?,?,?,?) " +
                            "ON CONFLICT(uuid) DO UPDATE SET name=excluded.name, ip=excluded.ip, last_seen=excluded.last_seen")) {
                ps.setString(1, p.getUniqueId().toString()); ps.setString(2, p.getName());
                ps.setString(3, ip); ps.setString(4, now()); ps.setString(5, now());
                ps.executeUpdate();
            } catch (SQLException ex) { ex.printStackTrace(); }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID uid = p.getUniqueId();
        // Staff who leave while spectating would otherwise come back stuck in spectator mode
        if (prevGM.containsKey(uid)) stopSpectating(p);
        rememberExempt(p); // their rank may have changed while they were playing
        pendingInput.remove(uid); viewPage.remove(uid); viewReports.remove(uid); frozenAt.remove(uid);
        if (silentQuit.remove(uid) || vanished.contains(uid)) e.quitMessage(null);
        if (isLocked(p)) staffAnnounce(prefix + "§c§l" + p.getName() + " §cdisconnected while frozen.");
        async(() -> {
            try (PreparedStatement ps = db.prepareStatement("UPDATE players SET last_seen=? WHERE uuid=?")) {
                ps.setString(1, now()); ps.setString(2, uid.toString());
                ps.executeUpdate();
            } catch (SQLException ex) { ex.printStackTrace(); }
        });
    }

    @EventHandler
    public void onGhostInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!ghostMode.contains(e.getPlayer().getUniqueId())) return;
        if (e.getClickedBlock() != null && e.getClickedBlock().getState() instanceof Container c) {
            e.setCancelled(true);
            if (e.getHand() != EquipmentSlot.HAND) return; // the event also fires for the other hand
            // Show a copy: opening the real container would move the lid and play the sound for everybody
            ItemStack[] contents = c.getInventory().getContents();
            Inventory view = Bukkit.createInventory(null, Math.min(54, (contents.length + 8) / 9 * 9), T_INSPECT);
            for (int i = 0; i < contents.length && i < view.getSize(); i++)
                if (contents[i] != null) view.setItem(i, contents[i].clone());
            e.getPlayer().openInventory(view);
            if (getConfig().getBoolean("ghost.notify-on-inspect", true))
                actionBar(e.getPlayer(), color(getConfig().getString("ghost.notify-message", "&8[Ghost] Silently inspecting container...")));
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  UTILITIES
    // ══════════════════════════════════════════════════════════════════════════

    private void staffAnnounce(String msg) {
        Bukkit.getOnlinePlayers().stream()
                .filter(p -> p.hasPermission("sentinel.use"))
                .forEach(p -> p.sendMessage(msg));
        getLogger().info(ChatColor.stripColor(msg));
    }

    private void noPerms(CommandSender p) { p.sendMessage(prefix + "§cYou don't have permission to do that."); }
    private void log(Level lvl, String msg) { getLogger().log(lvl, msg); }
    private void actionBar(Player p, String msg) { p.sendActionBar(LegacyComponentSerializer.legacySection().deserialize(msg)); }
    private void sfx(CommandSender to, Sound s) { if (to instanceof Player p) sfx(p, s); }
    private void sfx(Player p, Sound s) { sfx(p, s, 1f, 1f); }
    private void sfx(Player p, Sound s, float v, float pit) { p.playSound(p.getLocation(), s, v, pit); }
    private String color(String s) { return s == null ? "" : ChatColor.translateAlternateColorCodes('&', s); }

    private boolean canSeeVanished(Player viewer) {
        return staffSeeStaff && viewer.hasPermission("sentinel.use");
    }

    private String formatTime(long epochMillis) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date(epochMillis));
    }

    private void togSet(Set<UUID> set, Player p) {
        if (!set.remove(p.getUniqueId())) set.add(p.getUniqueId());
    }

    private void printBanner() {
        String[] lines = {
                "",
                "  ███████╗███████╗███╗   ██╗████████╗██╗███╗   ██╗███████╗██╗     ",
                "  ██╔════╝██╔════╝████╗  ██║╚══██╔══╝██║████╗  ██║██╔════╝██║     ",
                "  ███████╗█████╗  ██╔██╗ ██║   ██║   ██║██╔██╗ ██║█████╗  ██║     ",
                "  ╚════██║██╔══╝  ██║╚██╗██║   ██║   ██║██║╚██╗██║██╔══╝  ██║     ",
                "  ███████║███████╗██║ ╚████║   ██║   ██║██║ ╚████║███████╗███████╗ ",
                "  ╚══════╝╚══════╝╚═╝  ╚═══╝   ╚═╝   ╚═╝╚═╝  ╚═══╝╚══════╝╚══════╝",
                "",
                "  SentinelMC v" + version + " — by MarcialKT",
                "  Paper 1.20.6-1.21.x / 26.x | LuckPerms: " + (lpEnabled ? "Active" : "Not found (demotion disabled)"),
                ""
        };
        for (String l : lines) log(Level.INFO, l);
    }
}
package dev.marcialkt.sentinelmc;

import java.sql.*;
import java.util.*;

/**
 * SQL for mutes, punishment history, reports and saved on/off states.
 * No Bukkit classes in here, so it can be unit-tested without a server.
 */
final class ModerationStore {

    /** expires = null means permanent. */
    record Mute(String reason, String by, Long expires) {
        boolean active(long now) { return expires == null || expires > now; }
    }

    record Entry(String player, String type, String reason, String by, long time, Long expires) {}

    record Report(long id, String target, String reporter, String reason, long time) {}

    private final Connection db;

    ModerationStore(Connection db) { this.db = db; }

    /** Creates the 1.3 tables. The first time, old bans and staff warns are copied into the history. */
    void createTables() throws SQLException {
        try (Statement s = db.createStatement()) {
            boolean firstRun;
            try (ResultSet rs = s.executeQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='history'")) {
                firstRun = !rs.next();
            }
            s.execute("""
                CREATE TABLE IF NOT EXISTS mutes (
                    uuid TEXT PRIMARY KEY, reason TEXT NOT NULL, muted_by TEXT NOT NULL, expires INTEGER
                )""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS reports (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT NOT NULL, reporter TEXT NOT NULL,
                    reason TEXT NOT NULL, time INTEGER NOT NULL, closed_by TEXT
                )""");
            s.execute("CREATE TABLE IF NOT EXISTS flags (kind TEXT, id TEXT, PRIMARY KEY (kind, id))");
            if (firstRun) {
                db.setAutoCommit(false);
                try {
                    s.execute("""
                        CREATE TABLE history (
                            id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT NOT NULL, type TEXT NOT NULL,
                            reason TEXT NOT NULL, by_name TEXT NOT NULL, time INTEGER NOT NULL, expires INTEGER
                        )""");
                    s.execute("CREATE INDEX idx_history ON history(uuid)");
                    // Old timestamps are local time text ("2026-12-20 21:33"); 'utc' converts them.
                    s.execute("""
                        INSERT INTO history (uuid,type,reason,by_name,time,expires)
                        SELECT * FROM (
                            SELECT uuid, 'BAN', reason, banned_by,
                                   COALESCE(strftime('%s', timestamp, 'utc'), 0) * 1000 AS t, expires FROM bans
                            UNION ALL
                            SELECT uuid, 'STAFF WARN', reason, warned_by,
                                   COALESCE(strftime('%s', timestamp, 'utc'), 0) * 1000, NULL FROM staff_warns
                        ) ORDER BY t""");
                    db.commit();
                } catch (SQLException ex) {
                    db.rollback();
                    throw ex;
                } finally {
                    db.setAutoCommit(true);
                }
            }
        }
    }

    // ── Mutes ─────────────────────────────────────────────────────────────────

    Map<UUID, Mute> loadMutes(long now) throws SQLException {
        Map<UUID, Mute> out = new HashMap<>();
        try (Statement s = db.createStatement()) {
            s.executeUpdate("DELETE FROM mutes WHERE expires IS NOT NULL AND expires <= " + now);
            try (ResultSet rs = s.executeQuery("SELECT * FROM mutes")) {
                while (rs.next()) out.put(UUID.fromString(rs.getString("uuid")),
                        new Mute(rs.getString("reason"), rs.getString("muted_by"), nullableLong(rs, "expires")));
            }
        }
        return out;
    }

    void saveMute(UUID player, Mute m) throws SQLException {
        update("INSERT OR REPLACE INTO mutes (uuid,reason,muted_by,expires) VALUES (?,?,?,?)",
                player.toString(), m.reason(), m.by(), m.expires());
    }

    void deleteMute(UUID player) throws SQLException {
        update("DELETE FROM mutes WHERE uuid=?", player.toString());
    }

    // ── History ───────────────────────────────────────────────────────────────

    void addHistory(String uuid, String type, String reason, String by, long time, Long expires) throws SQLException {
        update("INSERT INTO history (uuid,type,reason,by_name,time,expires) VALUES (?,?,?,?,?,?)",
                uuid, type, reason, by, time, expires);
    }

    /** Newest first. uuid = null returns the entries of every player. */
    List<Entry> history(String uuid, int limit, int offset) throws SQLException {
        List<Entry> out = new ArrayList<>();
        try (PreparedStatement ps = db.prepareStatement(
                "SELECT h.*, COALESCE(p.name, h.uuid) AS player FROM history h LEFT JOIN players p ON p.uuid=h.uuid "
                        + "WHERE (?1 IS NULL OR h.uuid=?1) ORDER BY h.id DESC LIMIT ?2 OFFSET ?3")) {
            ps.setString(1, uuid); ps.setInt(2, limit); ps.setInt(3, offset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new Entry(rs.getString("player"), rs.getString("type"), rs.getString("reason"),
                        rs.getString("by_name"), rs.getLong("time"), nullableLong(rs, "expires")));
            }
        }
        return out;
    }

    /** Number of history entries of one type, or of every type when type is null. */
    int countHistory(String uuid, String type) throws SQLException {
        try (PreparedStatement ps = db.prepareStatement(
                "SELECT COUNT(*) FROM history WHERE uuid=?1 AND (?2 IS NULL OR type=?2)")) {
            ps.setString(1, uuid); ps.setString(2, type);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    // ── Reports ───────────────────────────────────────────────────────────────

    void addReport(String targetUuid, String reporter, String reason, long time) throws SQLException {
        update("INSERT INTO reports (uuid,reporter,reason,time) VALUES (?,?,?,?)", targetUuid, reporter, reason, time);
    }

    /** Open reports, oldest first, so nobody waits forever. */
    List<Report> openReports(int limit, int offset) throws SQLException {
        List<Report> out = new ArrayList<>();
        try (PreparedStatement ps = db.prepareStatement(
                "SELECT r.*, p.name AS target FROM reports r JOIN players p ON p.uuid=r.uuid "
                        + "WHERE r.closed_by IS NULL ORDER BY r.id LIMIT ? OFFSET ?")) {
            ps.setInt(1, limit); ps.setInt(2, offset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new Report(rs.getLong("id"), rs.getString("target"),
                        rs.getString("reporter"), rs.getString("reason"), rs.getLong("time")));
            }
        }
        return out;
    }

    int countOpenReports() throws SQLException {
        try (Statement s = db.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM reports WHERE closed_by IS NULL")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    /** Returns false if another staff member had already closed it. */
    boolean closeReport(long id, String by) throws SQLException {
        return update("UPDATE reports SET closed_by=? WHERE id=? AND closed_by IS NULL", by, id) > 0;
    }

    // ── Flags: on/off states that survive a restart (frozen, vanished, ...) ───

    Set<String> loadFlags(String kind) throws SQLException {
        Set<String> out = new HashSet<>();
        try (PreparedStatement ps = db.prepareStatement("SELECT id FROM flags WHERE kind=?")) {
            ps.setString(1, kind);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(rs.getString(1)); }
        }
        return out;
    }

    void saveFlag(String kind, String id, boolean on) throws SQLException {
        update(on ? "INSERT OR IGNORE INTO flags (kind,id) VALUES (?,?)" : "DELETE FROM flags WHERE kind=? AND id=?", kind, id);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private int update(String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps.executeUpdate();
        }
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }
}

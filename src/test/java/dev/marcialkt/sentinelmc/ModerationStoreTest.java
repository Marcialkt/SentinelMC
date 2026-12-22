package dev.marcialkt.sentinelmc;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ModerationStoreTest {

    private static final String BOB = "00000000-0000-0000-0000-000000000001";
    private Connection db;
    private ModerationStore store;

    /** Starts from a 1.2 database that already has one ban and one staff warn. */
    @BeforeEach
    void open() throws Exception {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        try (Statement s = db.createStatement()) {
            s.execute("CREATE TABLE players (uuid TEXT PRIMARY KEY, name TEXT)");
            s.execute("CREATE TABLE bans (uuid TEXT, reason TEXT, banned_by TEXT, timestamp TEXT, expires INTEGER)");
            s.execute("CREATE TABLE staff_warns (id INTEGER PRIMARY KEY, uuid TEXT, reason TEXT, warned_by TEXT, timestamp TEXT)");
            s.execute("INSERT INTO players VALUES ('" + BOB + "','Bob')");
            s.execute("INSERT INTO bans VALUES ('" + BOB + "','Griefing','Mod','2026-12-20 21:33',NULL)");
            s.execute("INSERT INTO staff_warns VALUES (1,'" + BOB + "','Rude','Owner','2026-12-19 10:00')");
        }
        store = new ModerationStore(db);
        store.createTables();
    }

    @AfterEach
    void close() throws Exception { db.close(); }

    @Test
    void importsOldPunishmentsOnlyOnce() throws Exception {
        store.createTables();
        List<ModerationStore.Entry> all = store.history(null, 10, 0);
        assertEquals(List.of("BAN", "STAFF WARN"), all.stream().map(ModerationStore.Entry::type).toList());
        assertEquals("Bob", all.get(0).player());
        assertNull(all.get(0).expires());
        assertEquals(new SimpleDateFormat("yyyy-MM-dd HH:mm").parse("2026-12-20 21:33").getTime(), all.get(0).time());
    }

    @Test
    void loadsOnlyMutesThatHaveNotEnded() throws Exception {
        UUID bob = UUID.fromString(BOB), other = UUID.randomUUID();
        store.saveMute(bob, new ModerationStore.Mute("Spam", "Mod", null));
        store.saveMute(other, new ModerationStore.Mute("Spam", "Mod", 1_000L));
        assertEquals(1, store.loadMutes(5_000).size());
        assertTrue(store.loadMutes(5_000).get(bob).active(Long.MAX_VALUE));
        store.deleteMute(bob);
        assertTrue(store.loadMutes(5_000).isEmpty());
    }

    @Test
    void aReportCanOnlyBeClosedOnce() throws Exception {
        store.addReport(BOB, "Ana", "Hacks", 1);
        long id = store.openReports(10, 0).get(0).id();
        assertTrue(store.closeReport(id, "Mod"));
        assertFalse(store.closeReport(id, "Mod2"));
        assertEquals(0, store.countOpenReports());
    }

    @Test
    void flagsAreSavedAndRemoved() throws Exception {
        store.saveFlag("frozen", BOB, true);
        store.saveFlag("frozen", BOB, true);
        assertEquals(1, store.loadFlags("frozen").size());
        assertTrue(store.loadFlags("vanished").isEmpty());
        store.saveFlag("frozen", BOB, false);
        assertTrue(store.loadFlags("frozen").isEmpty());
    }

    @Test
    void countsHistoryByType() throws Exception {
        store.addHistory(BOB, "WARN", "Spam", "Mod", 5, null);
        assertEquals(1, store.countHistory(BOB, "WARN"));
        assertEquals(3, store.countHistory(BOB, null));
        assertEquals("WARN", store.history(BOB, 1, 0).get(0).type());
    }
}

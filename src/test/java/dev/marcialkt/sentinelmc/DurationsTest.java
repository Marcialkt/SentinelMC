package dev.marcialkt.sentinelmc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DurationsTest {

    @Test
    void parsesEveryUnit() {
        assertEquals(30L * 60_000, Durations.parse("30m"));
        assertEquals(12L * 3_600_000, Durations.parse("12h"));
        assertEquals(7L * 86_400_000, Durations.parse("7d"));
        assertEquals(2L * 604_800_000, Durations.parse("2w"));
    }

    @Test
    void unitIsCaseInsensitive() {
        assertEquals(Durations.parse("7d"), Durations.parse("7D"));
    }

    @Test
    void rejectsTextThatIsNotADuration() {
        assertEquals(0, Durations.parse("Griefing"));
        assertEquals(0, Durations.parse("7"));
        assertEquals(0, Durations.parse("d"));
        assertEquals(0, Durations.parse("7days"));
        assertEquals(0, Durations.parse(""));
        assertEquals(0, Durations.parse(null));
    }
}

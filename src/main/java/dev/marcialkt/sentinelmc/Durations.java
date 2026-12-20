package dev.marcialkt.sentinelmc;

/**
 * Turns short duration text like "30m", "12h", "7d" or "2w" into milliseconds.
 * Kept free of any Bukkit classes so it can be unit-tested without a server.
 */
public final class Durations {

    private Durations() {}

    /** Returns the duration in milliseconds, or 0 if the text is not a valid duration. */
    public static long parse(String text) {
        if (text == null || !text.matches("\\d{1,5}[mhdwMHDW]")) return 0;
        long n = Long.parseLong(text.substring(0, text.length() - 1));
        return switch (Character.toLowerCase(text.charAt(text.length() - 1))) {
            case 'm' -> n * 60_000L;
            case 'h' -> n * 3_600_000L;
            case 'd' -> n * 86_400_000L;
            case 'w' -> n * 604_800_000L;
            default  -> 0;
        };
    }
}

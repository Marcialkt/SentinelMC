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

    /** Short text for a length, with the two biggest units: "7d", "1d 3h", "12m 30s". */
    public static String format(long ms) {
        long sec = Math.max(1, (ms + 999) / 1000);
        long[] size = {86_400, 3_600, 60, 1};
        String[] unit = {"d", "h", "m", "s"};
        StringBuilder out = new StringBuilder();
        int parts = 0;
        for (int i = 0; i < size.length && parts < 2; i++) {
            long n = sec / size[i];
            sec %= size[i];
            if (n > 0) out.append(out.isEmpty() ? "" : " ").append(n).append(unit[i]);
            if (!out.isEmpty()) parts++;
        }
        return out.toString();
    }
}

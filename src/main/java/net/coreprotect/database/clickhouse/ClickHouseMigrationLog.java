package net.coreprotect.database.clickhouse;

import java.sql.SQLException;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Progress logging for long-running ClickHouse migration statements. */
public final class ClickHouseMigrationLog {

    private static final Logger LOGGER = Logger.getLogger("CoreProtect");
    private static final int MAX_SQL_LENGTH = 160;

    @FunctionalInterface
    public interface SqlAction {
        void run() throws SQLException;
    }

    private ClickHouseMigrationLog() {
        throw new IllegalStateException("Utility class");
    }

    public static void info(String message) {
        LOGGER.info("[ClickHouse migration] " + message);
    }

    /** Runs the action, logging its start, its duration, and any failure. */
    public static void timed(String sql, SqlAction action) throws SQLException {
        String label = abbreviate(sql);
        info("Running: " + label);
        long start = System.nanoTime();
        try {
            action.run();
        }
        catch (SQLException | RuntimeException e) {
            LOGGER.log(Level.WARNING, "[ClickHouse migration] Failed after " + elapsed(start) + ": " + label + " (" + e.getMessage() + ")");
            throw e;
        }
        info("Done in " + elapsed(start) + ": " + label);
    }

    /** Logs how long each startup stage took; stages under 500ms are skipped, the total is always logged. */
    public static final class StartupTimer {
        private static final long QUIET_MILLIS = 500L;
        private final long begin = System.nanoTime();
        private long last = begin;

        public void lap(String stage) {
            long now = System.nanoTime();
            if ((now - last) / 1_000_000L >= QUIET_MILLIS) {
                info("Startup: " + stage + " took " + elapsed(last));
            }
            last = System.nanoTime();
        }

        public void finish() {
            info("Startup: ClickHouse initialization took " + elapsed(begin) + " in total");
        }
    }

    private static String elapsed(long startNanos) {
        long millis = (System.nanoTime() - startNanos) / 1_000_000L;
        return millis < 10_000L ? millis + "ms" : (millis / 1000L) + "s";
    }

    private static String abbreviate(String sql) {
        String flat = sql.replaceAll("\\s+", " ").trim();
        return flat.length() <= MAX_SQL_LENGTH ? flat : flat.substring(0, MAX_SQL_LENGTH) + "...";
    }
}

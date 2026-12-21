package net.coreprotect.database.clickhouse;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Logs ClickHouse work that takes a while: a line when it finishes, and a reminder while it is still running.
 * Descriptions must not contain player names, messages or other logged values.
 */
public final class ClickHouseSlowLog {

    private static final Logger LOGGER = Logger.getLogger("CoreProtect");
    private static final long SLOW_MILLIS = 1_000L;
    private static final long VERY_SLOW_MILLIS = 10_000L;
    private static final long FIRST_REMINDER_SECONDS = 30L;
    private static final long REMINDER_INTERVAL_SECONDS = 60L;

    private static final Set<Operation> RUNNING = ConcurrentHashMap.newKeySet();
    private static final ScheduledThreadPoolExecutor REMINDERS = createReminders();

    private ClickHouseSlowLog() {
        throw new IllegalStateException("Utility class");
    }

    /** Starts timing an operation. Close the result when the operation ends, whether or not it succeeded. */
    public static Operation track(final String description) {
        final Operation operation = new Operation(Objects.requireNonNull(description, "description"));
        RUNNING.add(operation);
        operation.reminder = REMINDERS.scheduleAtFixedRate(operation::remind, FIRST_REMINDER_SECONDS, REMINDER_INTERVAL_SECONDS, TimeUnit.SECONDS);
        return operation;
    }

    /** Logs work that has already finished, if it was slow. */
    public static void finished(final String description, final long startNanos) {
        final long millis = elapsedMillis(startNanos);
        if (millis >= SLOW_MILLIS) {
            LOGGER.log(millis >= VERY_SLOW_MILLIS ? Level.WARNING : Level.INFO, "[ClickHouse slow] " + description + " took " + format(millis));
        }
    }

    /** Describes the operations that have been running for at least a second, longest first. */
    public static List<String> running() {
        final List<Operation> operations = new ArrayList<>(RUNNING);
        operations.sort(Comparator.comparingLong((Operation operation) -> elapsedMillis(operation.startNanos)).reversed());
        final List<String> lines = new ArrayList<>();
        for (final Operation operation : operations) {
            final long millis = elapsedMillis(operation.startNanos);
            if (millis >= SLOW_MILLIS) {
                lines.add(operation.description + ", " + format(millis));
            }
        }
        return lines;
    }

    static String format(final long millis) {
        if (millis < 10_000L) {
            return millis + "ms";
        }
        final long seconds = millis / 1_000L;
        return seconds < 60L ? seconds + "s" : (seconds / 60L) + "m " + (seconds % 60L) + "s";
    }

    private static long elapsedMillis(final long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static ScheduledThreadPoolExecutor createReminders() {
        final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, task -> {
            final Thread thread = new Thread(task, "CoreProtect ClickHouse slow log");
            thread.setDaemon(true);
            return thread;
        });
        // The thread ends when no operation is being timed, so a plugin reload does not leave it behind.
        executor.setRemoveOnCancelPolicy(true);
        executor.setKeepAliveTime(10L, TimeUnit.SECONDS);
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    public static final class Operation implements AutoCloseable {

        private final String description;
        private final long startNanos = System.nanoTime();
        private volatile Future<?> reminder;

        private Operation(final String description) {
            this.description = description;
        }

        private void remind() {
            if (RUNNING.contains(this)) {
                LOGGER.warning("[ClickHouse slow] Still running after " + format(elapsedMillis(startNanos)) + ": " + description);
            }
        }

        @Override
        public void close() {
            if (!RUNNING.remove(this)) {
                return;
            }
            reminder.cancel(false);
            finished(description, startNanos);
        }
    }

}

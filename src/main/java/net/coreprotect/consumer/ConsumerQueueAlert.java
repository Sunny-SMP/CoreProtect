package net.coreprotect.consumer;

import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import net.coreprotect.config.Config;
import net.coreprotect.utility.Chat;
import net.coreprotect.utility.Color;
import net.coreprotect.utility.ErrorReporter;

/**
 * Warns the console and players with {@code coreprotect.dev} while the consumer queue holds more items than the
 * hidden {@code consumer-queue-alert} option allows. The option is off when it is missing or 0.
 */
public final class ConsumerQueueAlert {

    private static final Logger LOGGER = Logger.getLogger("CoreProtect");
    private static final String PERMISSION = "coreprotect.dev";
    private static final long CHECK_INTERVAL_SECONDS = 5L;
    private static final long REPEAT_NANOS = TimeUnit.MINUTES.toNanos(1L);

    private static ScheduledExecutorService checks;
    private static Long lastAlertNanos;

    private ConsumerQueueAlert() {
        throw new IllegalStateException("Utility class");
    }

    /** Checks the queue on its own thread, so the alert still works while the consumer or server thread is stuck. */
    public static synchronized void initialize() {
        shutdown();
        checks = Executors.newSingleThreadScheduledExecutor(task -> {
            final Thread thread = new Thread(task, "CoreProtect Queue Alert");
            thread.setDaemon(true);
            return thread;
        });
        checks.scheduleWithFixedDelay(ConsumerQueueAlert::run, CHECK_INTERVAL_SECONDS, CHECK_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    public static synchronized void shutdown() {
        if (checks != null) {
            checks.shutdownNow();
            checks = null;
        }
        lastAlertNanos = null;
    }

    private static void run() {
        try {
            check(System.nanoTime());
        }
        catch (final Exception e) {
            // An exception that escapes would cancel every later check
            ErrorReporter.report(e);
        }
    }

    static synchronized void check(final long nowNanos) {
        final int limit = Config.getGlobal().CONSUMER_QUEUE_ALERT;
        if (limit <= 0 || (lastAlertNanos != null && nowNanos - lastAlertNanos < REPEAT_NANOS)) {
            return;
        }

        // Items stay queued until they are committed, so a write that is stuck counts here. /co status also adds pending rollback updates.
        final int queued = Consumer.getConsumerSize(0) + Consumer.getConsumerSize(1);
        if (queued <= limit) {
            return;
        }

        lastAlertNanos = nowNanos;
        final String message = String.format(Locale.ROOT, "The consumer queue has %,d items (alert limit: %,d).", queued, limit);
        LOGGER.warning(message);
        for (final Player player : Bukkit.getOnlinePlayers()) {
            if (player.hasPermission(PERMISSION)) {
                Chat.sendMessage(player, Color.DARK_AQUA + "CoreProtect " + Color.WHITE + "- " + message);
            }
        }
    }
}

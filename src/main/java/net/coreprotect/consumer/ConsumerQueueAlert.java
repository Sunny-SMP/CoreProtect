package net.coreprotect.consumer;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import net.coreprotect.CoreProtect;
import net.coreprotect.config.Config;
import net.coreprotect.thread.Scheduler;
import net.coreprotect.utility.Chat;
import net.coreprotect.utility.Color;

/**
 * Warns the console and players with {@code coreprotect.dev} while the consumer queue holds more items than the
 * hidden {@code consumer-queue-alert} option allows. The option is off when it is missing or 0.
 */
public final class ConsumerQueueAlert {

    private static final Logger LOGGER = Logger.getLogger("CoreProtect");
    private static final String PERMISSION = "coreprotect.dev";
    private static final int CHECK_INTERVAL_TICKS = 100;
    private static final long REPEAT_NANOS = TimeUnit.MINUTES.toNanos(1L);

    private static Object checkTask;
    private static Long lastAlertNanos;

    private ConsumerQueueAlert() {
        throw new IllegalStateException("Utility class");
    }

    /** Checks the queue from the server thread, because the consumer thread may be the one that is stuck. */
    public static synchronized void initialize(final CoreProtect plugin) {
        shutdown();
        checkTask = Scheduler.scheduleSyncRepeatingTask(plugin, () -> check(System.nanoTime()), null, CHECK_INTERVAL_TICKS, CHECK_INTERVAL_TICKS);
    }

    public static synchronized void shutdown() {
        Scheduler.cancelTask(checkTask);
        checkTask = null;
        lastAlertNanos = null;
    }

    static synchronized void check(final long nowNanos) {
        final int limit = Config.getGlobal().CONSUMER_QUEUE_ALERT;
        if (limit <= 0 || (lastAlertNanos != null && nowNanos - lastAlertNanos < REPEAT_NANOS)) {
            return;
        }

        // Items stay queued until they are committed, so a write that is stuck counts here. /co status leaves it out.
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

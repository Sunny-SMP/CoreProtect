package net.coreprotect.consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import net.coreprotect.config.Config;

class ConsumerQueueAlertTest {

    private static final Logger LOGGER = Logger.getLogger("CoreProtect");
    private static final long START = -5L;

    private final List<String> console = new ArrayList<>();
    private final Player developer = mock(Player.class);
    private final Player moderator = mock(Player.class);
    private final Handler handler = new Handler() {
        @Override
        public void publish(final LogRecord record) {
            console.add(record.getLevel() + " " + record.getMessage());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    @BeforeEach
    void setUp() {
        LOGGER.addHandler(handler);
        when(developer.hasPermission("coreprotect.dev")).thenReturn(true);
        ConsumerQueueAlert.shutdown();
    }

    @AfterEach
    void tearDown() {
        LOGGER.removeHandler(handler);
        Config.getGlobal().CONSUMER_QUEUE_ALERT = 0;
        Consumer.consumer.clear();
        ConsumerQueueAlert.shutdown();
    }

    @Test
    void warnsConsoleAndDevelopersOverTheLimit() {
        queue(700, 501);
        Config.getGlobal().CONSUMER_QUEUE_ALERT = 1_200;

        checkAfterSeconds(0);

        assertEquals(List.of("WARNING The consumer queue has 1,201 items (alert limit: 1,200)."), console);
        verify(developer).sendMessage(contains("The consumer queue has 1,201 items (alert limit: 1,200)."));
        verify(moderator, never()).sendMessage(anyString());
    }

    @Test
    void repeatsAtMostOncePerMinute() {
        queue(20, 0);
        Config.getGlobal().CONSUMER_QUEUE_ALERT = 10;

        checkAfterSeconds(0);
        checkAfterSeconds(59);
        assertEquals(1, console.size());

        checkAfterSeconds(60);
        assertEquals(2, console.size());
        verify(developer, times(2)).sendMessage(anyString());
    }

    @Test
    void staysQuietAtTheLimitAndWhenOff() {
        queue(10, 0);
        Config.getGlobal().CONSUMER_QUEUE_ALERT = 10;
        checkAfterSeconds(0);
        Config.getGlobal().CONSUMER_QUEUE_ALERT = 0;
        checkAfterSeconds(1);

        assertEquals(List.of(), console);
        verify(developer, never()).sendMessage(anyString());
    }

    @Test
    void optionIsReadButNotWrittenToTheConfig(@TempDir final Path directory) throws IOException {
        assertEquals(100_000, load("consumer-queue-alert: 100000").CONSUMER_QUEUE_ALERT);

        final Config defaults = load("");
        assertEquals(0, defaults.CONSUMER_QUEUE_ALERT);
        final Path file = directory.resolve("config.yml");
        defaults.addMissingOptions(file.toFile());
        assertFalse(Files.readString(file).contains("consumer-queue-alert"));
    }

    private void checkAfterSeconds(final long seconds) {
        try (final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(developer, moderator));
            ConsumerQueueAlert.check(START + TimeUnit.SECONDS.toNanos(seconds));
        }
    }

    private static void queue(final int first, final int second) {
        Consumer.consumer.put(0, new ArrayList<>(Collections.nCopies(first, new Object[0])));
        Consumer.consumer.put(1, new ArrayList<>(Collections.nCopies(second, new Object[0])));
    }

    private static Config load(final String yaml) throws IOException {
        final Config config = new Config();
        config.load(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)));
        return config;
    }
}

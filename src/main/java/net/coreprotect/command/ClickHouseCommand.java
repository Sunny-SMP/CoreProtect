package net.coreprotect.command;

import net.coreprotect.config.Config;
import net.coreprotect.config.ConfigHandler;
import net.coreprotect.consumer.Consumer;
import net.coreprotect.consumer.process.Process;
import net.coreprotect.database.Database;
import net.coreprotect.database.DatabaseType;
import net.coreprotect.database.clickhouse.ClickHouseDatabase;
import net.coreprotect.database.clickhouse.ClickHouseSlowLog;
import net.coreprotect.language.Phrase;
import net.coreprotect.utility.Chat;
import net.coreprotect.utility.Color;
import net.coreprotect.utility.ErrorReporter;
import org.bukkit.command.CommandSender;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /co clickhouse [tables]}: shows the ClickHouse connection, writer, consumer and storage state.
 * Server-side figures come from ClickHouse system tables and are limited to the configured database and table prefix.
 */
public final class ClickHouseCommand {

    private static final int DEFAULT_TABLE_LIMIT = 5;

    private ClickHouseCommand() {
        throw new IllegalStateException("Command class");
    }

    static void runCommand(final CommandSender sender, final String label, final boolean permission, final String[] args) {
        final String safeLabel = (label == null || label.trim().isEmpty()) ? "co" : label.trim();
        if (!permission) {
            Chat.sendMessage(sender, Color.DARK_AQUA + "CoreProtect " + Color.WHITE + "- " + Phrase.build(Phrase.NO_PERMISSION));
            return;
        }
        final boolean allTables = args != null && args.length == 2 && args[1] != null && args[1].toLowerCase(Locale.ROOT).equals("tables");
        if (args != null && args.length > 1 && !allTables) {
            Chat.sendMessage(sender, Color.DARK_AQUA + "CoreProtect " + Color.WHITE + "- "
                    + Phrase.build(Phrase.MISSING_PARAMETERS, Color.WHITE, "/" + safeLabel + " clickhouse [tables]"));
            return;
        }
        final DatabaseType databaseType = ConfigHandler.databaseType;
        if (databaseType == null || !databaseType.isClickHouse()) {
            Chat.sendMessage(sender, Color.DARK_AQUA + "CoreProtect " + Color.WHITE + "- ClickHouse is not the active database"
                    + (databaseType == null ? "." : " (using " + databaseType.getDisplayName() + ")."));
            return;
        }

        final Thread thread = new Thread(() -> {
            try {
                sendStatus(sender, safeLabel, allTables);
            } catch (final Exception e) {
                ErrorReporter.report(e);
            }
        }, "CoreProtect ClickHouse status");
        thread.setDaemon(true);
        thread.start();
    }

    private static void sendStatus(final CommandSender sender, final String label, final boolean allTables) {
        final Config config = Config.getGlobal();
        final String database = config.CLICKHOUSE_DATABASE;
        final String prefix = ConfigHandler.prefix;
        final List<String> lines = new ArrayList<>();
        lines.add(Color.WHITE + "----- " + Color.DARK_AQUA + "CoreProtect ClickHouse" + Color.WHITE + " -----");
        lines.add(line("Database", database + ", prefix " + prefix));

        final String writer;
        if (Database.isClickHouseLockLost()) {
            writer = Color.RED + "write ownership lost";
        } else if (Database.hasActiveClickHouseLock()) {
            writer = "exclusive (database-lock)";
        } else {
            writer = config.DATABASE_LOCK ? Color.RED + "database-lock not held" : "shared (database-lock disabled)";
        }
        lines.add(line("Writer", writer));
        lines.add(line("Consumer", consumerState(config)));
        for (final String operation : ClickHouseSlowLog.running()) {
            lines.add(line("Running", operation));
        }

        final ClickHouseDatabase clickHouse;
        try {
            clickHouse = Database.getActiveClickHouseDatabase();
        } catch (final SQLException e) {
            lines.add(line("Server", Color.RED + "not initialized"));
            send(sender, lines);
            return;
        }

        try (final Connection connection = clickHouse.openConnection()) {
            serverLines(connection, lines);
            storageLines(connection, database, prefix, label, allTables, lines);
            backgroundLines(connection, database, prefix, lines);
            diskLines(connection, lines);
        } catch (final SQLException e) {
            lines.add(line("Server", Color.RED + "unreachable: " + e.getMessage()));
        }
        send(sender, lines);
    }

    private static String consumerState(final Config config) {
        if (Consumer.isPersistenceHalted()) {
            return Color.RED + "halted";
        }
        if (!Consumer.isRunning()) {
            return Color.RED + "not running";
        }
        final int queued;
        final int processing = Process.getCurrentConsumerSize();
        if (processing == 0) {
            queued = Consumer.getConsumerSize(0) + Consumer.getConsumerSize(1);
        } else {
            final int consumerId = (Consumer.currentConsumer == 1) ? 1 : 0;
            queued = Consumer.getConsumerSize(consumerId) + processing;
        }
        final String state = ConfigHandler.pauseConsumer ? Color.RED + "paused" + Color.WHITE : "running";
        return state + ", " + String.format(Locale.ROOT, "%,d", queued) + " queued, " + config.CLICKHOUSE_CONSUMER_DELAY + "ms delay";
    }

    private static void serverLines(final Connection connection, final List<String> lines) throws SQLException {
        final long started = System.nanoTime();
        try (final Statement statement = connection.createStatement(); final ResultSet rows = statement.executeQuery("SELECT version(), uptime()")) {
            final long pingMillis = (System.nanoTime() - started) / 1_000_000L;
            if (rows.next()) {
                lines.add(line("Server", "ClickHouse " + rows.getString(1) + ", up " + formatDuration(rows.getLong(2)) + ", " + pingMillis + "ms round trip"));
            }
        }
    }

    private static void storageLines(final Connection connection, final String database, final String prefix, final String label, final boolean allTables, final List<String> lines) {
        final String sql = "SELECT table, sum(rows), sum(data_compressed_bytes), sum(data_uncompressed_bytes), count() FROM system.parts"
                + " WHERE database=? AND startsWith(table,?) AND active GROUP BY table ORDER BY sum(data_compressed_bytes) DESC";
        try (final PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, database);
            statement.setString(2, prefix);
            long totalRows = 0;
            long totalCompressed = 0;
            long totalUncompressed = 0;
            long totalParts = 0;
            int tables = 0;
            final List<String> tableLines = new ArrayList<>();
            try (final ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    final long rowCount = rows.getLong(2);
                    final long compressed = rows.getLong(3);
                    final long uncompressed = rows.getLong(4);
                    final long parts = rows.getLong(5);
                    totalRows += rowCount;
                    totalCompressed += compressed;
                    totalUncompressed += uncompressed;
                    totalParts += parts;
                    tables++;
                    if (allTables || tableLines.size() < DEFAULT_TABLE_LIMIT) {
                        tableLines.add(Color.GREY + "  " + rows.getString(1) + ": " + Color.WHITE
                                + String.format(Locale.ROOT, "%,d", rowCount) + " rows, " + formatBytes(compressed) + ", "
                                + parts + (parts == 1 ? " part" : " parts"));
                    }
                }
            }
            final String ratio = totalCompressed > 0 ? String.format(Locale.ROOT, ", %.1fx compression", (double) totalUncompressed / totalCompressed) : "";
            lines.add(line("Storage", String.format(Locale.ROOT, "%,d", totalRows) + " rows in " + tables + " tables, "
                    + formatBytes(totalCompressed) + " on disk" + ratio + ", " + String.format(Locale.ROOT, "%,d", totalParts) + " active parts"));
            lines.addAll(tableLines);
            if (!allTables && tables > DEFAULT_TABLE_LIMIT) {
                lines.add(Color.GREY + "  ... " + (tables - DEFAULT_TABLE_LIMIT) + " more (/" + label + " clickhouse tables)");
            }
        } catch (final SQLException e) {
            lines.add(line("Storage", Color.RED + "unavailable: " + e.getMessage()));
        }
    }

    private static void backgroundLines(final Connection connection, final String database, final String prefix, final List<String> lines) {
        final String mutations = "SELECT countIf(NOT is_done), countIf(NOT is_done AND latest_fail_reason!='') FROM system.mutations WHERE database=? AND startsWith(table,?)";
        try (final PreparedStatement statement = connection.prepareStatement(mutations)) {
            statement.setString(1, database);
            statement.setString(2, prefix);
            try (final ResultSet rows = statement.executeQuery()) {
                if (rows.next()) {
                    final long pending = rows.getLong(1);
                    final long failing = rows.getLong(2);
                    lines.add(line("Mutations", pending + " pending" + (failing > 0 ? ", " + Color.RED + failing + " failing" : "")));
                }
            }
        } catch (final SQLException e) {
            lines.add(line("Mutations", Color.RED + "unavailable: " + e.getMessage()));
        }

        final String merges = "SELECT count(), sum(total_size_bytes_compressed) FROM system.merges WHERE database=? AND startsWith(table,?)";
        try (final PreparedStatement statement = connection.prepareStatement(merges)) {
            statement.setString(1, database);
            statement.setString(2, prefix);
            try (final ResultSet rows = statement.executeQuery()) {
                if (rows.next()) {
                    final long running = rows.getLong(1);
                    lines.add(line("Merges", running + " running" + (running > 0 ? " (" + formatBytes(rows.getLong(2)) + ")" : "")));
                }
            }
        } catch (final SQLException e) {
            lines.add(line("Merges", Color.RED + "unavailable: " + e.getMessage()));
        }
    }

    private static void diskLines(final Connection connection, final List<String> lines) {
        try (final Statement statement = connection.createStatement();
             final ResultSet rows = statement.executeQuery("SELECT name, free_space, total_space FROM system.disks WHERE total_space>0 ORDER BY name")) {
            while (rows.next()) {
                final long free = rows.getLong(2);
                final long total = rows.getLong(3);
                final String value = (free * 10 < total ? Color.RED : "") + formatBytes(free) + " free of " + formatBytes(total);
                lines.add(line("Disk " + rows.getString(1), value));
            }
        } catch (final SQLException e) {
            // system.disks needs extra grants on some setups; the disk line is optional.
        }
    }

    private static String line(final String key, final String value) {
        return Color.DARK_AQUA + key + ": " + Color.WHITE + value;
    }

    private static void send(final CommandSender sender, final List<String> lines) {
        for (final String message : lines) {
            Chat.sendMessage(sender, message);
        }
    }

    static String formatBytes(final long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        final String[] units = {"KiB", "MiB", "GiB", "TiB", "PiB"};
        double value = bytes;
        int unit = -1;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        return String.format(Locale.ROOT, "%.2f %s", value, units[unit]);
    }

    static String formatDuration(final long seconds) {
        final long days = seconds / 86_400;
        final long hours = (seconds % 86_400) / 3_600;
        final long minutes = (seconds % 3_600) / 60;
        if (days > 0) {
            return days + "d " + hours + "h";
        }
        if (hours > 0) {
            return hours + "h " + minutes + "m";
        }
        return minutes + "m " + (seconds % 60) + "s";
    }
}

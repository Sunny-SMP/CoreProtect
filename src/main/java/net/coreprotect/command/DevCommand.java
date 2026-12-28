package net.coreprotect.command;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;

import net.coreprotect.command.lookup.LookupWorker;
import net.coreprotect.command.ui.UiFlag;
import net.coreprotect.config.ConfigHandler;
import net.coreprotect.database.statement.UserStatement;
import net.coreprotect.language.Phrase;
import net.coreprotect.utility.Chat;
import net.coreprotect.utility.Color;
import net.coreprotect.utility.ErrorReporter;

/**
 * {@code /co dev [type] <id>}: names what an internal database ID stands for. Each type counts its IDs separately, so
 * without a type every match is shown.
 */
final class DevCommand implements Subcommand {

    private static final String PERMISSION = "coreprotect.dev";

    enum IdType {
        MOB("Mob", ConfigHandler.CacheType.ENTITIES, "mob", "entity"),
        BLOCK("Block/item", ConfigHandler.CacheType.MATERIALS, "block", "item", "material"),
        BLOCKDATA("Block data", ConfigHandler.CacheType.BLOCKDATA, "blockdata"),
        PAINTING("Painting", ConfigHandler.CacheType.ART, "painting", "art"),
        WORLD("World", ConfigHandler.CacheType.WORLDS, "world"),
        USER("User", null, "user", "player");

        private final String title;
        private final ConfigHandler.CacheType cacheType;
        private final List<String> names;

        IdType(final String title, final ConfigHandler.CacheType cacheType, final String... names) {
            this.title = title;
            this.cacheType = cacheType;
            this.names = List.of(names);
        }

        static IdType fromName(final String name) {
            final String normalized = name.toLowerCase(Locale.ROOT);
            for (final IdType type : values()) {
                if (type.names.contains(normalized)) {
                    return type;
                }
            }
            return null;
        }

        /** Returns the stored name, or null if no row uses this ID. */
        private String resolve(final Connection connection, final int id) {
            final String value = cacheType == null ? UserStatement.getName(connection, id) : ConfigHandler.getIdentifierValue(cacheType, id);
            return value == null || value.isEmpty() ? null : value;
        }
    }

    @Override
    public String name() {
        return "dev";
    }

    @Override
    public String permission() {
        return PERMISSION;
    }

    /** The permission is off even for ops, and the console counts as an op, so the console is let through here. */
    @Override
    public boolean canUse(final CommandSender sender) {
        return sender instanceof ConsoleCommandSender || sender.hasPermission(PERMISSION);
    }

    static List<String> typeNames() {
        final List<String> names = new ArrayList<>();
        for (final IdType type : IdType.values()) {
            names.add(type.names.get(0));
        }
        return names;
    }

    @Override
    public void execute(final CommandSender sender, final Command command, final String label, final String[] fullArgs) {
        if (!canUse(sender)) {
            Chat.sendMessage(sender, Color.DARK_AQUA + "CoreProtect " + Color.WHITE + "- " + Phrase.build(Phrase.NO_PERMISSION));
            return;
        }
        final IdType type = fullArgs.length == 3 ? IdType.fromName(fullArgs[1]) : null;
        final int id = fullArgs.length == 2 || type != null ? parseId(fullArgs[fullArgs.length - 1]) : -1;
        if (id < 1) {
            Chat.sendMessage(sender, Color.DARK_AQUA + "CoreProtect " + Color.WHITE + "- "
                    + Phrase.build(Phrase.MISSING_PARAMETERS, Color.WHITE, "/" + label + " dev [" + String.join("|", typeNames()) + "] <id>"));
            return;
        }

        final List<IdType> types = type == null ? Arrays.asList(IdType.values()) : List.of(type);
        new LookupWorker(sender, UiFlag.FORCE_CHAT) {
            @Override
            protected void query(final Statement statement) {
                try {
                    final List<String> lines = describe(statement.getConnection(), types, id);
                    if (isSenderConnected()) {
                        lines.forEach(line -> Chat.sendMessage(sender, line));
                    }
                }
                catch (final SQLException | RuntimeException e) {
                    ErrorReporter.report(e);
                    deliverError(Color.DARK_AQUA + "CoreProtect " + Color.WHITE + "- Could not read ID " + id + ". See the console for the error.");
                }
            }
        }.start();
    }

    static int parseId(final String text) {
        try {
            return Integer.parseInt(text);
        }
        catch (final NumberFormatException e) {
            return -1;
        }
    }

    static List<String> describe(final Connection connection, final List<IdType> types, final int id) {
        final List<String> lines = new ArrayList<>();
        for (final IdType type : types) {
            final String value = type.resolve(connection, id);
            if (value != null) {
                lines.add(Color.DARK_AQUA + type.title + " " + id + ": " + Color.WHITE + value);
            }
        }
        if (lines.isEmpty()) {
            final String subject = types.size() == 1 ? types.get(0).title.toLowerCase(Locale.ROOT) + " ID " : "ID ";
            lines.add(Color.DARK_AQUA + "CoreProtect " + Color.WHITE + "- Nothing found for " + subject + id + ".");
        }
        return lines;
    }
}

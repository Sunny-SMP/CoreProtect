package net.coreprotect.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.util.Arrays;
import java.util.List;

import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import net.coreprotect.command.DevCommand.IdType;
import net.coreprotect.config.ConfigHandler;
import net.coreprotect.database.statement.UserStatement;
import net.coreprotect.utility.Color;

class DevCommandTest {

    private static final List<IdType> ALL = Arrays.asList(IdType.values());

    private final Connection connection = mock(Connection.class);
    private MockedStatic<ConfigHandler> config;
    private MockedStatic<UserStatement> users;

    @BeforeEach
    void storeIdentifiers() {
        config = mockStatic(ConfigHandler.class);
        config.when(() -> ConfigHandler.getIdentifierValue(ConfigHandler.CacheType.ENTITIES, 4098)).thenReturn("zombie");
        config.when(() -> ConfigHandler.getIdentifierValue(ConfigHandler.CacheType.MATERIALS, 4098)).thenReturn("minecraft:stone");
        users = mockStatic(UserStatement.class);
        users.when(() -> UserStatement.getName(connection, 4098)).thenReturn("Notch");
        users.when(() -> UserStatement.getName(connection, 5)).thenReturn("");
    }

    @AfterEach
    void closeMocks() {
        users.close();
        config.close();
    }

    @Test
    void showsEveryMatchWithoutAType() {
        assertEquals(List.of(
                Color.DARK_AQUA + "Mob 4098: " + Color.WHITE + "zombie",
                Color.DARK_AQUA + "Block/item 4098: " + Color.WHITE + "minecraft:stone",
                Color.DARK_AQUA + "User 4098: " + Color.WHITE + "Notch"), DevCommand.describe(connection, ALL, 4098));
    }

    @Test
    void showsOnlyTheRequestedType() {
        assertEquals(List.of(Color.DARK_AQUA + "Mob 4098: " + Color.WHITE + "zombie"), DevCommand.describe(connection, List.of(IdType.MOB), 4098));
    }

    @Test
    void saysWhenNothingUsesTheId() {
        assertTrue(DevCommand.describe(connection, ALL, 5).get(0).endsWith("Nothing found for ID 5."));
        assertTrue(DevCommand.describe(connection, List.of(IdType.USER), 5).get(0).endsWith("Nothing found for user ID 5."));
    }

    @Test
    void parsesTypesAndIds() {
        assertEquals(IdType.MOB, IdType.fromName("Entity"));
        assertEquals(IdType.USER, IdType.fromName("player"));
        assertNull(IdType.fromName("nope"));
        assertEquals(4098, DevCommand.parseId("4098"));
        assertEquals(-1, DevCommand.parseId("zombie"));
        assertEquals(-1, DevCommand.parseId("99999999999"));
    }

    @Test
    void needsThePermissionExceptForTheConsole() {
        final Player player = mock(Player.class);
        final DevCommand command = new DevCommand();

        assertFalse(command.canUse(player));
        when(player.hasPermission("coreprotect.dev")).thenReturn(true);
        assertTrue(command.canUse(player));
        assertTrue(command.canUse(mock(ConsoleCommandSender.class)));
    }
}

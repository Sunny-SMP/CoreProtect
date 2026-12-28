package net.coreprotect.database.lookup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mockStatic;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import net.coreprotect.config.ConfigHandler;

class SpawnerLookupTest {

    private static final int SPAWNER = 10;
    private static final int STONE = 11;
    private static final int ZOMBIE = 4098;
    private static final int UNKNOWN_ID = 9999;

    private MockedStatic<ConfigHandler> config;

    @BeforeEach
    void storeIdentifiers() {
        config = mockStatic(ConfigHandler.class);
        config.when(() -> ConfigHandler.getIdentifierValue(ConfigHandler.CacheType.MATERIALS, SPAWNER)).thenReturn("minecraft:spawner");
        config.when(() -> ConfigHandler.getIdentifierValue(ConfigHandler.CacheType.MATERIALS, STONE)).thenReturn("minecraft:stone");
        config.when(() -> ConfigHandler.getIdentifierValue(ConfigHandler.CacheType.ENTITIES, ZOMBIE)).thenReturn("zombie");
    }

    @AfterEach
    void closeMocks() {
        config.close();
    }

    @Test
    void namesTheMobOfASpawner() {
        final String mobType = SpawnerLookup.mobType(SPAWNER, ZOMBIE);

        assertEquals("minecraft:zombie", mobType);
        assertEquals("zombie spawner", SpawnerLookup.displayName("spawner", mobType));
    }

    @Test
    void leavesOtherRowsAlone() {
        assertNull(SpawnerLookup.mobType(STONE, ZOMBIE));
        assertNull(SpawnerLookup.mobType(SPAWNER, 0));
        assertNull(SpawnerLookup.mobType(SPAWNER, UNKNOWN_ID));
        assertEquals("spawner", SpawnerLookup.displayName("spawner", null));
    }
}

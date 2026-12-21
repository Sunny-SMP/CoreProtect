package net.coreprotect.model.rollback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.coreprotect.model.entity.EntityContainerRollbackUpdate;
import net.coreprotect.model.entity.EntitySpawnData;

class RollbackRowKeyTest {

    @Test
    void readsTimeAndPositionFromRollbackRows() {
        assertKey(RollbackRowKey.fromRow(row(1_766_300_000)));
        assertKey(RollbackRowKey.fromRow(row(1_766_300_000L)));
    }

    @Test
    void rowsWithoutTimeAndPositionHaveNoKey() {
        assertNull(RollbackRowKey.fromRow(null));
        assertNull(RollbackRowKey.fromRow(new Object[] { 1L, null, null, null, null, null, null, null, null, 0 }));
        assertNull(RollbackRowKey.fromRow(new Object[11]));
        assertNull(RollbackRowKey.fromRow(row(-1)));
    }

    @Test
    void entityContainerUpdatesKeepTheKey() {
        final EntityContainerRollbackUpdate update = new EntityContainerRollbackUpdate("user", EntitySpawnData.releaseClaim(1), List.<Object[]>of(row(1_766_300_000)), 0, false);

        assertEquals(1, update.getRows().size());
        assertEquals(7L, update.getRows().get(0)[0]);
        assertEquals(0, update.getRows().get(0)[9]);
        assertKey(RollbackRowKey.fromRow(update.getRows().get(0)));
    }

    private static Object[] row(final Number time) {
        return new Object[] { 7L, time, 3, -120, 64, 45, 1, 0, 1, 0, 2, -1, null, null, 0, 0 };
    }

    private static void assertKey(final RollbackRowKey key) {
        assertNotNull(key);
        assertEquals(1_766_300_000L, key.getTime());
        assertEquals(2, key.getWorldId());
        assertEquals(-120, key.getX());
        assertEquals(45, key.getZ());
    }
}

package net.coreprotect.database.clickhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.coreprotect.model.rollback.RollbackRowKey;

class ClickHouseSlowLogTest {

    @Test
    void formatsDurations() {
        assertEquals("950ms", ClickHouseSlowLog.format(950));
        assertEquals("12s", ClickHouseSlowLog.format(12_400));
        assertEquals("10m 50s", ClickHouseSlowLog.format(650_000));
    }

    @Test
    void listsOnlyOperationsRunningForASecond() throws InterruptedException {
        try (final ClickHouseSlowLog.Operation ignored = ClickHouseSlowLog.track("test operation")) {
            assertFalse(isListed());
            Thread.sleep(1_100L);
            assertTrue(isListed());
        }
        assertFalse(isListed());
    }

    @Test
    void rollbackTargetsAreFilteredBySortingKey() {
        final Map<Long, RollbackRowKey> keys = Map.of(7L, new RollbackRowKey(100, 1, -5, 6), 8L, new RollbackRowKey(200, 2, 3, -4));

        assertEquals(" PREWHERE family='block' AND (wid,x,z,time,rowid) IN ((1,-5,6,100,7),(2,3,-4,200,8))",
                ClickHouseTargetResolver.keyPrewhere(ClickHouseFamily.BLOCK, List.of(7L, 8L), keys));
    }

    private static boolean isListed() {
        return ClickHouseSlowLog.running().stream().anyMatch(line -> line.startsWith("test operation"));
    }
}

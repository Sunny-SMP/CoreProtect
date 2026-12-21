package net.coreprotect.model.rollback;

/**
 * Time and position of a logged row. ClickHouse sorts events by these columns, so knowing them lets a row be found
 * without scanning the whole event table for its row ID.
 */
public final class RollbackRowKey {

    private static final int ROW_TIME = 1;
    private static final int ROW_X = 3;
    private static final int ROW_Z = 5;
    private static final int ROW_WORLD = 10;
    private static final long MAX_TIME = 0xffff_ffffL;

    private final long time;
    private final int worldId;
    private final int x;
    private final int z;

    public RollbackRowKey(final long time, final int worldId, final int x, final int z) {
        if (time < 0 || time > MAX_TIME || worldId < 0) {
            throw new IllegalArgumentException("Invalid rollback row key");
        }
        this.time = time;
        this.worldId = worldId;
        this.x = x;
        this.z = z;
    }

    /** Reads the key from a raw rollback row, or returns null if the row does not carry its time and position. */
    public static RollbackRowKey fromRow(final Object[] row) {
        if (row == null || row.length <= ROW_WORLD || !(row[ROW_TIME] instanceof Number) || !(row[ROW_X] instanceof Integer)
                || !(row[ROW_Z] instanceof Integer) || !(row[ROW_WORLD] instanceof Integer)) {
            return null;
        }
        final long time = ((Number) row[ROW_TIME]).longValue();
        final int worldId = (Integer) row[ROW_WORLD];
        if (time < 0 || time > MAX_TIME || worldId < 0) {
            return null;
        }
        return new RollbackRowKey(time, worldId, (Integer) row[ROW_X], (Integer) row[ROW_Z]);
    }

    public long getTime() {
        return time;
    }

    public int getWorldId() {
        return worldId;
    }

    public int getX() {
        return x;
    }

    public int getZ() {
        return z;
    }

}

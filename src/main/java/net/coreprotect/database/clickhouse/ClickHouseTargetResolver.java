package net.coreprotect.database.clickhouse;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLDataException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.logging.Logger;

import net.coreprotect.model.rollback.RollbackRowKey;

final class ClickHouseTargetResolver {

    private static final int SELECT_BATCH_SIZE = 5_000;
    // Each keyed row adds up to 65 characters, and ClickHouse rejects statements over 256 KiB by default.
    private static final int KEYED_BATCH_SIZE = 2_000;
    private static final Logger LOGGER = Logger.getLogger("CoreProtect");

    private final ClickHouseJdbc jdbc;
    private final String eventTable;
    private final UUID datasetId;
    private final UUID producerId;

    ClickHouseTargetResolver(ClickHouseJdbc jdbc, String database, String prefix, UUID datasetId, UUID producerId) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        String validatedPrefix = ClickHouseIdentifiers.requirePrefix(prefix);
        eventTable = ClickHouseIdentifiers.qualified(database, validatedPrefix, "event_data");
        this.datasetId = Objects.requireNonNull(datasetId, "datasetId");
        this.producerId = Objects.requireNonNull(producerId, "producerId");
    }

    ClickHouseTargetResolver(ClickHouseJdbc jdbc, String database, String prefix, UUID datasetId) {
        this(jdbc, database, prefix, datasetId, ClickHouseStorageIdentity.producerIdFor(Objects.requireNonNull(datasetId, "datasetId")));
    }

    Map<Long, ClickHouseEventPointer> resolve(ClickHouseFamily family, List<Long> requestedRowIds) throws SQLException {
        return resolveRows(family, requestedRowIds, Map.of(), null, true);
    }

    Map<Long, ClickHouseEventPointer> resolveAvailable(final ClickHouseFamily family, final List<Long> requestedRowIds, final Map<Long, RollbackRowKey> keys) throws SQLException {
        return resolveRows(family, requestedRowIds, keys, null, false);
    }

    Map<Long, ClickHouseEventPointer> resolveAvailableBlocks(final List<Long> requestedRowIds, final Map<Long, RollbackRowKey> keys, final Map<Long, Integer> actions) throws SQLException {
        return resolveRows(ClickHouseFamily.BLOCK, requestedRowIds, keys, Objects.requireNonNull(actions, "actions"), false);
    }

    private Map<Long, ClickHouseEventPointer> resolveRows(final ClickHouseFamily family, final List<Long> requestedRowIds, final Map<Long, RollbackRowKey> keys, final Map<Long, Integer> actions, final boolean requireAll) throws SQLException {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(keys, "keys");
        List<Long> rowIds = new ArrayList<>(uniqueRowIds(requestedRowIds, family.getTableName()));
        Map<Long, ClickHouseEventPointer> pointers = new LinkedHashMap<>();
        if (rowIds.isEmpty()) {
            return pointers;
        }
        try (Connection connection = jdbc.openConnection()) {
            final List<Long> keyed = new ArrayList<>();
            for (final Long rowId : rowIds) {
                if (keys.get(rowId) != null) {
                    keyed.add(rowId);
                }
            }
            for (int offset = 0; offset < keyed.size(); offset += KEYED_BATCH_SIZE) {
                resolveBatch(connection, family, keyed.subList(offset, Math.min(offset + KEYED_BATCH_SIZE, keyed.size())), keys, pointers, actions);
            }

            // Rows without a key, or no longer stored under it, can only be found by scanning for the row ID.
            final List<Long> remaining = new ArrayList<>();
            int missed = 0;
            for (final Long rowId : rowIds) {
                if (!pointers.containsKey(rowId)) {
                    remaining.add(rowId);
                    missed += keys.get(rowId) != null ? 1 : 0;
                }
            }
            if (missed > 0) {
                LOGGER.warning("[ClickHouse slow] " + missed + " of " + keyed.size() + " " + family.getTableName()
                        + " rows were not found by time and position; scanning the event table by row ID");
            }
            for (int offset = 0; offset < remaining.size(); offset += SELECT_BATCH_SIZE) {
                resolveBatch(connection, family, remaining.subList(offset, Math.min(offset + SELECT_BATCH_SIZE, remaining.size())), null, pointers, actions);
            }
        }
        if (requireAll && pointers.size() != rowIds.size()) {
            throw new SQLDataException("Unable to resolve " + (rowIds.size() - pointers.size()) + " ClickHouse " + family.getTableName() + " row IDs");
        }
        return pointers;
    }

    private void resolveBatch(final Connection connection, final ClickHouseFamily family, final List<Long> rowIds, final Map<Long, RollbackRowKey> keys, final Map<Long, ClickHouseEventPointer> pointers, final Map<Long, Integer> actions) throws SQLException {
        if (rowIds.isEmpty()) {
            return;
        }
        final boolean keyed = keys != null;
        final StringJoiner placeholders = new StringJoiner(",");
        if (!keyed) {
            for (int ignored = 0; ignored < rowIds.size(); ignored++) {
                placeholders.add("?");
            }
        }
        String sql = "SELECT rowid,producer_id,batch_sequence,batch_ordinal,time,wid,x,z" + (actions == null ? "" : ",action") + " FROM " + eventTable + " FINAL"
                + (keyed ? keyPrewhere(family, rowIds, keys) : "")
                + " WHERE family=? AND lookup_kind=0"
                + " AND (dataset_id=toUUID(?) OR (dataset_id=toUUID('" + ClickHouseSchema.ZERO_UUID + "') AND write_version<" + ClickHouseSchema.VERSION + "))"
                + (family == ClickHouseFamily.ENTITY_SPAWN ? " AND origin_x IS NOT NULL"
                        : ClickHouseSchema.rollbackProjection(family.getTableName()) != null ? " AND action IS NOT NULL" : "")
                + (keyed ? "" : " AND rowid IN(" + placeholders + ")");
        final String description = "Rollback target lookup (" + rowIds.size() + " " + family.getTableName() + " rows by " + (keyed ? "time and position" : "row ID only, scans the event table") + ")";
        try (final ClickHouseSlowLog.Operation ignored = ClickHouseSlowLog.track(description); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, family.getTableName());
            statement.setString(2, datasetId.toString());
            if (!keyed) {
                for (int index = 0; index < rowIds.size(); index++) {
                    statement.setLong(index + 3, rowIds.get(index));
                }
            }
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    long rowId = resultSet.getLong(1);
                    ClickHouseEventPointer pointer;
                    try {
                        UUID resolvedProducerId = resolveProducerId(resultSet.getString(2));
                        pointer = new ClickHouseEventPointer(datasetId, family, resolvedProducerId, resultSet.getLong(3), resultSet.getInt(4), rowId, resultSet.getInt(5), resultSet.getInt(6), resultSet.getInt(7), resultSet.getInt(8));
                    }
                    catch (IllegalArgumentException exception) {
                        throw new SQLDataException("Invalid ClickHouse " + family.getTableName() + " event pointer for row " + rowId, exception);
                    }
                    if (pointers.putIfAbsent(rowId, pointer) != null) {
                        throw new SQLIntegrityConstraintViolationException("ClickHouse " + family.getTableName() + " row ID " + rowId + " resolves to multiple committed facts");
                    }
                    if (actions != null) {
                        Object action = resultSet.getObject(9);
                        if (!(action instanceof Number)) {
                            throw new SQLDataException("ClickHouse block row " + rowId + " has no action");
                        }
                        actions.put(rowId, ((Number) action).intValue());
                    }
                }
            }
        }
    }

    /** Every version of a row shares these sorting key columns, so filtering on them before FINAL merges is safe. */
    static String keyPrewhere(final ClickHouseFamily family, final List<Long> rowIds, final Map<Long, RollbackRowKey> keys) {
        final StringJoiner tuples = new StringJoiner(",");
        for (final Long rowId : rowIds) {
            final RollbackRowKey key = keys.get(rowId);
            tuples.add("(" + key.getWorldId() + "," + key.getX() + "," + key.getZ() + "," + key.getTime() + "," + rowId + ")");
        }
        return " PREWHERE family='" + family.getTableName() + "' AND (wid,x,z,time,rowid) IN (" + tuples + ")";
    }

    private UUID resolveProducerId(String rawProducerId) {
        if (rawProducerId == null || rawProducerId.isEmpty() || ClickHouseSchema.ZERO_UUID.equals(rawProducerId)) {
            return producerId;
        }
        UUID parsed = UUID.fromString(rawProducerId);
        return parsed.getMostSignificantBits() == 0L && parsed.getLeastSignificantBits() == 0L ? producerId : parsed;
    }

    private static Set<Long> uniqueRowIds(List<Long> requestedRowIds, String target) {
        Set<Long> unique = new LinkedHashSet<>();
        for (Long rowId : Objects.requireNonNull(requestedRowIds, "requestedRowIds")) {
            if (rowId == null || rowId < 1) {
                throw new IllegalArgumentException("ClickHouse " + target + " targets require positive row IDs");
            }
            unique.add(rowId);
        }
        return unique;
    }

}

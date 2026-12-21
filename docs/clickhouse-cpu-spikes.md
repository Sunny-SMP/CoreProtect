# Investigating ClickHouse CPU spikes

Use this when the ClickHouse dashboard shows a sudden jump in "CPU Usage (cores)".

## 1. Find the query that used the CPU

Check the "Selected Bytes/second" chart first. If it spikes at the same time as CPU, a SELECT is the likely
cause rather than a merge.

List the most CPU-heavy queries around the spike. Adjust the time window, and note that `event_time` uses the
server's time zone and is the time the query finished:

```sql
SELECT
    event_time,
    query_duration_ms,
    ProfileEvents['OSCPUVirtualTimeMicroseconds'] / 1e6 AS cpu_s,
    round(cpu_s / greatest(query_duration_ms / 1000, 0.001), 1) AS avg_cores,
    formatReadableQuantity(read_rows) AS rows,
    formatReadableSize(read_bytes) AS bytes,
    user,
    client_name,
    query
FROM system.query_log
WHERE type = 'QueryFinish'
  AND event_time BETWEEN '2026-12-21 12:48:00' AND '2026-12-21 12:52:00'
ORDER BY cpu_s DESC
LIMIT 10
FORMAT Vertical;
```

To list only CoreProtect lookups in a window:

```sql
SELECT event_time, query_duration_ms,
       formatReadableQuantity(read_rows) AS rows,
       formatReadableSize(read_bytes) AS bytes,
       round(ProfileEvents['OSCPUVirtualTimeMicroseconds'] / 1e6, 1) AS cpu_s,
       position(query, 'type IN') > 0 AS has_include,
       position(query, 'user_id IN') > 0 AS has_user
FROM system.query_log
WHERE type = 'QueryFinish'
  AND event_time BETWEEN '2026-12-21 12:40:00' AND '2026-12-21 12:55:00'
  AND query LIKE '%coreprotectLookupUnion%'
ORDER BY event_time;
```

To rule out merges:

```sql
SELECT event_time, event_type, table, duration_ms, formatReadableSize(size_in_bytes)
FROM system.part_log
WHERE event_time BETWEEN '2026-12-21 12:48:00' AND '2026-12-21 12:52:00'
ORDER BY duration_ms DESC
LIMIT 10;
```

## 2. Match the query to a command

Read the query text to work out which command produced it:

- `COUNT(*) as count,MIN(time) as min_time` with `coreprotectLookupUnion`: the page count of a `/co lookup`.
- `_key_x >= A AND _key_x <= B` with a small range (for example 11 blocks wide): a radius lookup such as
  `/co near` or `/co l r:5`.
- `time > ...` / `time <= ...`: the lookup had `t:`. No time predicate means no `t:`.
- `user_id IN(...)`: the lookup had `u:`.
- `type IN(...)`: the lookup had `i:` / `include:`.

Then look in the server log around the same time for the matching command.

A lookup that reads billions of rows when its filters should match only a few is the problem to look for.

## 3. The 2026-12-21 incident

At 12:50 one query used about 8 cores on the dashboard: 28.9 s, 437 CPU-seconds, 18.56 billion rows,
300.73 GiB read. It was a `/co near` (radius 5, no `t:`) count query in world 4097.

Cause: on the count/page pass, `LookupRaw` only pushed the time filter into the ClickHouse event scan. The
radius was applied outside a `UNION ALL`, so the primary key `(family, wid, x, z, ...)` was never used. The
count also read from the metadata index (`lookup_kind=1`), which is keyed by user and can't be narrowed by
location. Every row of the block, container, entity_container, item and entity_interaction families was
scanned.

Status (2026-12-21): the fix below is written and compiles, but it is not committed, deployed or verified.
A manual run of the new block count query on ClickHouse 26.3 returned count 0 without error. It is not yet
known whether 0 is correct for that area (see section 5).

Proposed fix (in `LookupRaw`, `ClickHouseLookup`, `ClickHouseSchema`):

- Radius lookups on ClickHouse push `wid`, `x` and `z` bounds into the event scan as `PREWHERE` on key
  columns. The original location filter still runs outside, so results don't change.
- Radius lookups no longer use the user-keyed metadata index.
- The block source becomes two scans joined with `UNION ALL`: rows inside the box, and rows outside it whose
  `rowid` belongs to an entity that is now inside the box. This keeps entity spawn rows that match by the
  entity's current location.
- entity_container and entity_interaction are not narrowed when the lookup also matches entities by their
  current location. Those families can still be scanned in full.

No schema change. It also affects radius rollbacks and restores, which share the same query builder.

## 4. Risks of the fix

- Wrong results with no error: if the pushed filter dropped rows, radius lookups would show fewer results
  and radius rollbacks would be incomplete. Compare totals between the old and new jar before trusting it.
- SQL errors: ClickHouse could reject the generated SQL. A manual test on ClickHouse 26.3 ran without error.
- Slower large-radius user lookups: `/co l u:X r:500` now scans by location instead of the user index.
- Longer SQL: the entity spawn subquery appears one more time, which could hit `max_query_size` (256 KiB by
  default) with many loaded entities.

To back out, put the old jar back and restart. Stored data is not affected.

## 5. Checking the fix

Check that block rows exist in the area first. This uses the primary key and is cheap:

```sql
SELECT lookup_kind, count(), min(y), max(y), min(time), max(time)
FROM coreprotect_new_prod.co_event_data
WHERE family = 'block' AND wid = 4097
  AND x BETWEEN -44308 AND -44298
  AND z BETWEEN -40947 AND -40937
GROUP BY lookup_kind;
```

Then, at a spot with known activity, run `/co near` and a small `/co rollback r:5 t:10m` preview on both the
old and new jar and confirm the totals match. Check `read_rows` in `system.query_log` for the new queries:
it should be thousands to millions, not billions.

The ClickHouse web UI sends each statement as a separate request, so `USE` does not carry over. Prefix table
names with `coreprotect_new_prod.` there.

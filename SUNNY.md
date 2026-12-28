# Sunny fork changes

This is the Sunny-SMP fork of [PlayPro/CoreProtect](https://github.com/PlayPro/CoreProtect).
All fork work lives on the `sunny` branch as a linear series of commits on top of
upstream `master`. To update, fetch upstream `master` and rebase `sunny` onto it
(never merge).

List the fork's commits with `git log <upstream-master>..sunny`.

## Features

### `#players` filter

Adds a `#players` hashtag (alias `#playeronly`) and an `e:#*` exclude for
`lookup`, `rollback` and `restore`. Both leave out every user without a UUID,
such as `#hopper`, `#tnt`, or names logged through the API.

- Parsing: `UserParser`, `CommandParser`, `MessageFilterParser`.
- Query side: `LookupRaw`, `StandardLookupThread`, `UserStatement`.
- New helper `model/lookup/NonPlayerUsers`.
- Documented in `docs/commands.md` and `docs/api/version/v7.md`.

### `a:death` lookup action

Restores `a:death` support, which upstream dropped. Lives in `ActionParser`,
`LookupActions` and `LookupCommand`. A later commit fixes the incompatibility check
after an upstream rebase.

### Configurable teleport command

New `teleport-command` config option. Clicking coordinates in lookup results
runs this command instead of `/co teleport`. Empty (the default) keeps the
old behavior.

- Placeholders: `{world}`, `{x}`, `{y}`, `{z}`.
- Example: `tppos {x} {y} {z} {world}`.
- Applies to chat output and to the lookup and inspector dialogs.
- Code: `Config`, `ChatUtils.getTeleportCommand`, `TeleportCommand.teleportFromUi`.

### Tab completion rewrite

`TabHandler` is largely rewritten.

- `key: value` params no longer repeat the key (`action: action:block`).
- Never returns `null`, which made Bukkit suggest player names. Works from the console.
- New suggestions: `apply`, `cancel`, `teleport`, `give`, `consumer`, `network-debug`.
- Comma-separated `user`, `material` and `action` lists complete per item. Actions
  that `ActionParser` won't combine are skipped.
- The previous token counts as the key only when the current one has no colon.
- Time completion follows `TimeParser`: all units, chaining, decimals and ranges.
- Radius completion: any length, `AxBxC` sizes, `#` keywords. `purge` offers only `a:kill`.
- `LEGACY_` materials are skipped, including in the shelf fallback. The legacy
  `getMaterial(name, true)` fallback is gone, so legacy material support is no longer loaded.

### Spawner type in lookups

`/co lookup` and the block inspector name the mob of a placed or broken spawner,
such as `zombie spawner`. The hover text shows `Data: minecraft:zombie` instead
of the internal entity ID.

- Works for rows logged before this change, because the ID was already stored.
- Spawners logged without a mob, or with an ID that is not known, still show as `spawner`.
- Code: `SpawnerLookup`, `StandardLookupThread`, `BlockLookup`.

## Diagnostics

### Build info at startup

The build embeds the git commit, commit time and dirty flag in
`coreprotect-build.properties` (via `git-commit-id-maven-plugin`). The plugin
logs a one-line build summary at startup.

`/co status` (alias `/co version`) shows the commit and branch next to the version,
such as `CoreProtect v25.0 (commit 1a2b3c4, sunny).` A commit ending in `-dirty`
means the jar was built with uncommitted changes.

Code: `services/BuildMetadata`, `PluginInitializationService`, `StatusCommand`.

### ClickHouse migration and startup timing

- Each migration statement is timed.
- The log shows the schema version found, the target version, and when the v6
  upgrade starts and finishes.
- Each startup reconciliation step gets a `timer.lap(...)` line: server checks,
  schema upgrade, physical schema validation, storage identity, lookup index
  recovery, dataset and producer checks, reservation floors, batch sequence and
  row ids.

Code: `ClickHouseMigrationLog` (with its `StartupTimer`), `ClickHouseDatabase`,
`ClickHouseSchemaUpgrade`, `ClickHouseStartupReconciler`, `patch/script/__2_25_1`.

### `/co clickhouse` status command

`/co clickhouse` (alias `/co ch`) shows the ClickHouse state. It needs the
`coreprotect.status` permission and works only when ClickHouse is the active
database. It shows:

- Database and table prefix.
- Writer mode: exclusive (`database-lock`), shared, or ownership lost.
- Consumer state, queue size and `clickhouse-consumer-delay`.
- ClickHouse work that has been running for over a second, with its duration.
- Server version, uptime and round-trip time.
- Storage: rows, compressed size, compression ratio and active parts, in
  total and for the 5 largest tables. `/co clickhouse tables` lists every table.
- Pending and failing mutations, and running merges.
- Free space per ClickHouse disk. This line is left out if the account cannot
  read `system.disks`.

The server figures come from `system.parts`, `system.mutations`,
`system.merges` and `system.disks`. They count only tables in the configured
database whose names start with the prefix. Code: `command/ClickHouseCommand`,
`CommandRouter`.

### `/co dev` ID lookup

`/co dev [type] <id>` names what an internal database ID stands for, for example
`/co dev mob 4098`. Types: `mob`, `block`, `blockdata`, `painting`, `world`, `user`.

- Each type counts its IDs separately. Without a type, every match is shown.
- It needs `coreprotect.dev`, which has to be given explicitly: neither ops nor
  `coreprotect.*` include it. The console can always use it.
- Code: `DevCommand`, `CommandRouter`, `TabHandler`.

### Slow ClickHouse work

Lines starting with `[ClickHouse slow]` show what is taking time:

- Work that took over 1 second is logged when it finishes, as a warning from
  10 seconds.
- Work still running after 30 seconds is logged then, and every 60 seconds after.
- Covered: rollback target lookups, entity state lookups, lookup and rollback
  queries, consumer writes and whole consumer passes.
- Lookup lines name the kind of filters used, never player names or messages.

Code: `ClickHouseSlowLog`.

### Consumer queue alert

The hidden `consumer-queue-alert` option warns when more items than this are
waiting to be saved. It is not written to `config.yml`, so add it by hand, for
example `consumer-queue-alert: 100000`. Missing or `0` turns it off. `/co reload`
applies a change.

- The warning goes to the console and to players with `coreprotect.dev`. That
  permission has to be given explicitly: neither ops nor `coreprotect.*` include it.
- The queue is checked every 5 seconds on a separate thread, so the warning still
  goes out while the consumer or the server thread is stuck. It repeats at most
  once a minute while the queue is over the limit.
- The count includes items that are being written but are not committed yet.
  `/co status` also adds rollback updates that are still waiting to be written, so
  it can show a higher number.

Code: `ConsumerQueueAlert`, `Config`.

## Performance

### Rollback updates find rows by time and position

After a rollback or restore, the consumer looks up each affected row before
marking it. Upstream searches by row ID only, which scans most of `event_data`
and blocks the consumer for minutes on a large table. The fork also passes the
row's time, world, x and z, which are part of the table's sorting key.

- No schema change. Servers with and without this change can share a database.
- Rows without a time and position, or not found under them, still use the row ID
  scan. The log says so when that happens.
- Upstream groups up to 50,000 rows per lookup since `d38dbe75`, but still searches
  by row ID. The fork passes the time and position into those grouped lookups too.
- Code: `RollbackRowKey`, `ClickHouseTargetResolver`,
  `ClickHouseConsumerWriteBatch`, `RollbackUpdateProcess`, `Consumer`,
  `EntitySpawnRollbackHandler`.

## Build

### Maven update

- Dependency versions moved into `<properties>`. Newer Paper API, FAWE, HikariCP,
  ClickHouse client, AdvancedChestsAPI and log4j. log4j is now `provided`.
- JUnit and Mockito imported through their BOMs.
- Default lifecycle plugins pinned. Enforcer now requires Maven 3.9.0+, JDK 25+
  and dependency convergence.
- Reproducible jars via `project.build.outputTimestamp`.
- The shade plugin's `dependency-reduced-pom.xml` goes to `target/`.
- Bytecode target stays Java 11, but building needs JDK 25 because `paper-api`
  is Java 25 bytecode.

### Branch name

`project.branch` is `sunny`. An empty branch is a release build. Any other
value makes the build a `-dev` pre-release, which sorts below a plain `25.0`
release. That fails the startup version check against a database last written
by a release build, so the branch is named `sunny` (earlier commit used
`development`).

## Maintenance notes

- Don't cite fork commit hashes in this file. Every rebase replaces them.
- `docs/commands.md` uses CRLF line endings upstream.
  Edits must keep the bytes as they are.
- Upstream gitignores `mvnw`/`mvnw.cmd` and `src/test`. Don't commit either.

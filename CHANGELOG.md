# Changelog

## [Unreleased]

### Changes
- Commands, datapack functions, command blocks and command minecarts now run on the main thread
  after regions finish. Servers with a `#minecraft:tick` function wait for regions every tick.
- `regions.mergeRadius` minimum is now 2.
- NeoForge config changes now apply on the next server start.
- Fabric: force-loaded chunks with no player nearby no longer get random ticks or mob spawning
  (matches vanilla).
- The fallback chat message is only sent to operators.
- A blank `compatibility.reportApiKey` now turns off report uploads.
- Fabric: a broken config file is backed up and regenerated instead of crashing.
- `compatibility.forceSerialMods` now accepts mod IDs containing `-`.

### Added
- `/tessellate compat` command: shows whether parallel ticking is on, the forced-serial mods, and
  every main-thread entity/block entity type and where it was set.
- `/tessellate fallback reset` command (dev mode): turns parallel ticking back on after a fallback.
- `compatibility.mainThreadBlockEntities` config option.
- `guard.devMode` config option, on by default in dev environments: throws on cross-region block
  writes, logs fallback stack traces and skips report uploads.
- `tessellate:main_thread` entity type and block entity type tags.

### API
- New: `registerMainThreadEntityId`, `registerMainThreadBlockEntityId`, `leaseRegion`,
  `executeGlobally`, `executeOnEntity`, `supplyOnRegion`, `supplyOnMainThread`,
  `isParallelTickingActive`, `isWorkerThread`, `apiVersion`.
- `ownsCurrentRegion` now also takes a `ChunkPos`, an `Entity`, or a position and radius.
- `requireCurrentRegion` no longer throws on the main thread.
- Exceptions in queued `executeOnRegion`/`executeOnMainThread` work are logged instead of crashing
  the server.
- `executeOnRegion` work is no longer lost when a level unloads or scoped ticking is off.
- `hasMainThreadBlockEntityTypes` is deprecated.
- Published to Maven as `org.texboobcat:tessellate-{common,fabric,neoforge}`.
- Added a mod developer guide: `docs/supporting-tessellate.md`.

### Fixes
- Fixed a crash or misrouted work when workers read region ownership during a region update.
- Fixed workers reading chunk ticket levels while the main thread updated them.
- Fixed throttled regions never ticking some entities and block entities.
- Fixed regions skipping a tick when a player crossed a chunk border.
- Fixed a possible server hang when a worker task failed to start.
- Fixed two threads ticking the same region after leaving async mode.
- Fixed one busy dimension throttling the others.
- Fixed queued region tasks being delayed or run out of order.
- Fixed possible stalls in the unbound passes and the chunk spawn fallback.
- Fixed a stuck worker freezing the next singleplayer world.
- Fixed portals being built off the main thread.
- Fixed player teleports and dimension changes (e.g. ender pearls) running on workers.
- Fixed endermen teleporting into blocks.
- Fixed entity moves and removals from the main thread (disconnects, `/tp`, clear-lag mods)
  racing workers, which could also lose an entity.
- Fixed entity callbacks running out of order.
- Fixed section-enter events in barrier mode.
- Fixed delayed neighbour updates acting on a block that had since been replaced (possible dupe).
- Fixed a leak when a block entity was removed during its own tick.
- Fixed NeoForge comparator updates forcing serial mode.
- Fixed command block replays loading unloaded chunks.
- Fixed mob cap slots leaking when another mod cancelled a spawn.
- Fixed spawn hooks that move a mob forcing serial spawning.
- Fixed duplicate map IDs.
- Fixed a crash when an item frame holding a map was broken.
- Fixed races in saved data, Fabric block API lookups and NeoForge capability listeners.
- Fixed NeoForge capability invalidation from tick events crashing pipes in a ticking region.
- Fixed commands run by mods on a worker running immediately.
- Fixed a crash in `/tessellate violations`.
- Fixed de-opped players still receiving the region map.
- Fixed duplicate serial fallback reports.
- Fixed the region overlay going blank at low TPS or under `/tick freeze`, drawing outside its
  frame, and staying after leaving a server.
- Fixed a client memory leak after leaving a world.

### Performance
- Command blocks and mod-run commands no longer hold the server back on the slowest region.
- Redstone updates at region edges only wait for nearby regions.
- Spawning no longer queues behind slow regions.
- Much faster entity searches over large areas.
- Less over-throttling after lag spikes.
- Faster server start: compatibility rules download in parallel during world load.
- Lower overhead on entity, block entity, spawning, redstone and scheduled tick hot paths.

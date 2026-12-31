# Changelog

## [1.4.5] - 2026-12-31

### Performance
- Higher TPS with many players and entities: entity tracking now uses several threads. Turn it off with
  `regions.parallelEntityTracking` if a mod that hides or disguises entities misbehaves.

### Fixes
- NeoForge: fixed a crash (`tessellate$lock is null`) when an Applied Energistics 2 network loads.
- Fixed crashes at startup when another mod redirects the same Minecraft code as Tessellate.
- Fixed changes that other mods make to entity ticking, scheduled ticks and chunk ticking range being ignored,
  or running once per region.

## [1.4.4] - 2026-12-31

### Fixes
- NeoForge: fixed a crash (`VerifyError` in `KineticNetwork.calculateCapacity`) with Create Aeronautics and
  another mod that changes the same Create code.

## [1.4.3] - 2026-12-30

### Fixes
- Fixed the server freezing with Lithium when hoppers run in several regions.
- Fixed game events sometimes missing sculk sensors and other listeners with Lithium.
- Fixed a crash when a mod looks up an entity without a UUID, such as with Ars Nouveau familiars.
- NeoForge: fixed Immersive Engineering conveyors sometimes moving an entity twice in a tick, or crashing.
- NeoForge: fixed crashes with Ars Nouveau when familiars are summoned or removed while other regions run.
- Fixed crashes with Naturalist when large animals load or unload while other regions run.
- NeoForge: fixed crashes with Iron's Spells 'n Spellbooks when spells are used in several regions at once.
- Fixed mobs sometimes taking wrong paths through chunks that have just loaded.
- Fixed rare crashes and block entities skipping ticks when chunks load or unload, or players join or leave,
  while regions run.
- NeoForge: fixed Create rotation networks not being protected between regions when Create Aeronautics is
  installed.
- NeoForge: fixed a crash with Curios when endermen look at players in several regions.
- NeoForge: fixed a crash with Create Aeronautics when plungers are launched or removed in several regions.
- NeoForge: fixed crashes with Create Aeronautics when hot air balloons, borehead bearings, redstone magnets,
  docking connectors, ropes, lodestone compasses or levitite blend are used in several regions, and when
  two regions assemble a contraption at once.
- NeoForge: fixed Create Aeronautics propellers in different regions pushing entities the wrong way, and hot
  air balloons in different regions lifting at the wrong point.
- NeoForge: fixed crashes, broken wire networks and wrong energy amounts with Immersive Engineering when
  wires, connectors, breakers, lamps, radio towers, fluid pipes or metal presses are used in several regions.
- NeoForge: fixed crashes with Applied Energistics 2, Ender IO and Modonomicon when several regions run, and
  wrong energy amounts in ME networks.
- NeoForge: fixed Modern Industrialization multiblock machines crashing or forcing serial ticking when they
  run in several regions, and not noticing when one of their blocks was changed.
- NeoForge: fixed Immersive Portals logging an error for every packet an entity sends from a region.
- NeoForge: much faster entity searches in worlds with many dragons or other mobs that have several parts.
- Much higher TPS with many players spread out over a world with many entities.
- Fixed the server freezing when another mod makes a mob or projectile extremely fast, such as Iron's Spells
  daggers near an Aether whirlwind.
- NeoForge: fixed lag spikes with Mowzie's Mobs when an Elokosa looks for a place to leap to.
- Fixed a memory leak with ServerCore: every chunk that ever changed stayed in memory.
- Fixed false "did not inject" errors in the log with Simple Voice Chat.
- `/tessellate phases` now shows how long the server waits for regions, as `region-waits`. The old `wait`
  value was always 0.

## [1.4.2] - 2026-12-27

### Fixes
- Fixed serial fallbacks with Quark when animals look for feeding troughs in several regions, and animals
  walking to the wrong trough. Thanks to @noshricardo.
- Fixed the server freezing with C2ME when a scheduled tick, such as flowing water, loads a chunk.
  Thanks to @noshricardo.
- NeoForge: fixed a crash or serial fallback when mods make fake players in several regions at once.
- Fixed a crash (`VerifyError` in `SubLevelEntityCollision.collide`) with Sable and some of its add-ons.
- Fixed crashes at startup when another mod changes the same Create or Sable code as Tessellate.

## [1.4.1] - 2026-12-26

### Added
- FastSuite 6.0.7 support: recipe lookups in regions use an index instead of waiting for FastSuite's
  thread pool.

### Fixes
- Fixed a crash (`VerifyError` in `ServerSubLevel.tick`) with Sable and Gadgets & Gizmos installed.
- Fixed shapeless recipes sometimes not matching, or crashing, when they are looked up in several
  regions at once.

## [1.4.0] - 2026-12-26

### Fixes
- A beacon, or any other block entity that searches for entities, just outside a region no longer
  crashes the server or forces serial ticking when that region runs past the end of a server tick.
- Entity searches on the main thread (events, other mods) wait for a running region that can reach
  the searched area. So does removing an entity there or moving it to another chunk section.
- Beacons, conduits, daylight detectors, trial spawners and vault displays no longer stop working in
  a throttled region, or in one that keeps running past the end of the tick.
- The server no longer hangs with `compatibility.serializeEntityTicks` on when an entity just
  outside a region ticks while that region is running.
- Sticky pistons in a throttled region no longer let go of their block.
- Removed block entities, such as blocks a piston has moved, no longer stay in memory.
- Players no longer miss a tick when chunks close to them unload.
- Villagers in a slow or throttled region no longer search for beds and job sites in almost every
  tick, which slowed the region down further.
- A tick that a slow region schedules in a chunk of another region keeps its full delay.
- Fixed serial fallbacks with Sable when villagers, seats, arrows, explosions or dropped items are on
  or near a moving structure.
- Fixed entities jumping to wrong positions near Sable structures.
- Fixed a server crash without an error message with Sable versions before 2.0.
- Fixed serial fallbacks, crashes and mixed-up items with Create 6.0.10 when its machines, redstone
  links, stock networks or trains are in several regions.
- Fixed serial fallbacks when mods create fake players in several regions at once, or while the chunks
  around the world spawn are not loaded.
- Fixed serial fallbacks when a block reads or changes blocks in unloaded chunks, such as long Create
  track curves and chain conveyors at the edge of the loaded area. The chunk is loaded, as in vanilla.
- Fixed a serial fallback when a region checks the scheduled ticks of another one.
- Fixed block changes on Sable structures not showing for players, and crops and other random ticks
  not working there, when C2ME is installed.
- Fixed mobs and items slipping off moving Sable structures in slow regions.
- Fixed the server freezing for minutes when a Sable structure with entities on it jumps far within
  one tick.
- Fixed a serial fallback when a Sable structure that jumps far takes entities into another region.
- Fixed a serial fallback when a fast entity, such as TNT from a cannon, flies into unloaded chunks.
- Fixed entities and falling concrete powder that move far within one tick loading or generating all
  chunks on their way, which stalled the server.
- Fixed a serial fallback when the ender dragon ticks before the End island has loaded.
- Fixed serial fallbacks when a villager, bee or other mob is moved far from its bed, hive, target or
  path.
- Fixed serial fallbacks and crashes when villagers in different regions search for beds and job
  sites at once.
- Fixed a serial fallback when a block changes while a mob in another region finishes its path.
- Fixed blocks placed in different regions at once mixing up their place events on NeoForge.
- Fixed new entities and block entities sometimes missing their first tick in a busy region, which put
  Create gantries and other moving machines out of step.
- Scheduled ticks due at the same time no longer run out of order when several regions schedule some
  at once.

### Changes
- A slow region with players in it no longer holds up the server. When its time is up it stops
  between two entities, block entities or blocks and goes on in the next server tick. Its players
  still tick at 20 TPS.
- Redstone in a slow region keeps its timing. Scheduled ticks there count the region's own ticks, and
  `Level.getGameTime()` on a worker is the time at which the region's current tick began.
- With more slow regions than worker threads, those with players in them go first.
- `TessellateApi.leaseRegion` can return while a slow region is partway through its tick. No entity
  or block entity is ever stopped halfway.
- With `regions.adaptiveThrottling` off, a slow region falls behind on its own. Set
  `regions.asyncRegionLoops` to false as well to slow the whole server instead.
- `/tessellate regions` shows the TPS each region really reaches and how many regions are behind.
- Block entities just outside a region that is still busy skip the tick with it. The region starts
  its next tick once they have had their turn. A block moved by a piston there keeps moving, but
  does not push entities meanwhile.
- Fixed a serial fallback when a cartographer unlocks a map trade, when a dolphin leads a player to
  treasure, and when a treasure map is generated outside the main thread.
- Fixed a crash or serial fallback when mobs or blocks in different regions drop loot at once.
- Fixed serial fallbacks when a player joins, leaves, changes dimension or moves while mobs in other
  regions look for players or send updates, and in boss fights and raids.
- Fixed a serial fallback when a pet teleports to an owner whose surroundings have not loaded yet.
- Fixed players sometimes no longer earning some advancements until they rejoin.
- Fixed crashes while profiling the server with regions ticking in parallel.
- Fixed a server crash when a Sable 2.x structure loses its last block while it breaks apart, or
  right before an autosave.
- Fixed lost scores, statistics and advancements, and rewards given twice, when a player earns them
  in two regions at once.
- Fixed a possible server hang when ropes or joints of Sable structures are added in several regions.
- Redstone and other block changes that make no difference to physics cost much less with Sable.
- A Sable structure and the area around it tick as one region.
- With `regions.sectionShift` at 0 or 1, `regions.mergeRadius` is at least 7 or 4, so that regions
  stay further apart than a conduit reaches.
- A slow region starts its next tick as soon as it can, not only at the start of a server tick. One
  that needed slightly over 50 ms used to run at 10 TPS.
- Adaptive throttling slows a region only as far as needed, not in steps of 1/2, 1/4 and 1/8.
- `/tessellate regions` and the overlay show a throttled region's rate as a percentage.
- Villagers and other mobs in different regions no longer wait for each other when they search for
  beds and job sites.
- Block and entity lookups in regions cost less.

## [1.3.2]

### Fixes
- Autosave and logging out no longer save a player while their region ticks, which could crash
  the server or leave the player's data unsaved.
- Jade 15.6.0 to 15.11.1: server-side tooltip data no longer reads a block or entity while its
  region ticks.
- Lithostitched 1.6.8 to 1.8.1: picking a villager's type is safe on region threads.
- Simple Voice Chat 2.6.0 to 2.6.28: voice chat connect, disconnect and reconnect events, and the
  plugin callbacks for them, run on the server thread.
- Hunger Strike 9.0.0: its shared start-of-tick hunger record is thread-safe.

## [1.3.1]

### Added
- Built-in Sable support: Sable no longer forces serial ticking, and no longer crashes the server
  when sub-levels change blocks on several region threads at once (#31). Covers Sable 1.0.4 to
  2.0.7 on Fabric and NeoForge, except one neighbour-read patch on Fabric 2.0.0 and 2.0.1.
  With a newer Sable, or with one of its block-change or physics-body patches disabled, regions
  tick serially.
- `/tessellate compat` lists the patches applied to other mods and their status.
- Compatibility reports show whether patches for other mods applied.
- `-Dtessellate.patches.disable` JVM flag turns off patches for other mods (patch ids, `sable.*`
  or `*`).

### Fixes
- Region threads can read chunks from mods that manage their own chunk holders, such as Sable's
  plot chunks, instead of falling back with `unloaded_chunk`.
- Sable: a sub-level breaking blocks as it lands (on ice, for example) no longer hangs the
  server.
- Sable: the server no longer hangs when its physics tick waits for a region whose thread has
  Sable block changes to apply, or pushes a sub-level (a sub-level landing on TNT, for example).
- Sable: sub-level lookups by UUID, physics chunk tickets and Create contraptions joining a
  physics scene are safe from region threads; a section can no longer be added to the physics
  scene twice.
- Explosions that reach blocks another region owns, such as a sub-level hit by TNT, break their
  own region's blocks at once and the rest on the main thread, instead of writing them from the
  wrong region thread.

### API
- New: `registerWorkerChunkResolver`, for mods that keep chunks outside the chunk map. API
  version 3.

### Performance
- Sable block changes from region threads reach its physics in batches (0.6 to 19 TPS in a
  four-region observer-clock benchmark).

## [1.3.0]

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

# Supporting Tessellate in your mod

This guide is for mod authors whose mod crashes, misbehaves or forces a serial fallback under
Tessellate, or who want to make sure it won't. Most mods need nothing. Mods that keep global
mutable state, touch the world at positions they were not called for, or run world logic from
server-tick events may need a few lines.

## The threading model

Tessellate splits each level into **regions**: groups of entity-ticking chunks far enough apart
that nothing in one can reach the other in a tick. Each region ticks its entities, block entities,
scheduled ticks and block events on a pooled **worker thread**.

Three things follow from that:

1. **Code running in a region tick may touch the world inside that region only.** Entity ticks,
   block entity ticks, `tick`/`randomTick` on blocks, and block events are all region code.
2. **Regions run concurrently with each other.** Global state shared between them (a static
   `HashMap`, a cache keyed by position, a counter) is touched from several threads at once.
3. **Regions keep running while the main thread works.** In the default asynchronous mode
   (`regions.asyncRegionLoops = true`) a region can still be mid-tick while the main thread runs
   server-tick events, packet handlers, commands and scheduled `server.execute` work. Tessellate
   pauses the owner automatically for vanilla `setBlock` and `getBlockEntity` calls and for player
   packets in the player's own area. Anything else that reads or writes the world from the main
   thread must ask first (see [`leaseRegion`](#main-thread-code-touching-the-world)).

Positions no region owns (chunks that are loaded but not entity-ticking) belong to the main thread.

## Which call do I need?

| You are in... | and want to... | use |
| --- | --- | --- |
| a region tick | touch a position your region owns | nothing; check with `ownsCurrentRegion` if unsure |
| a region tick | touch a position another region may own | `executeOnRegion(level, pos, work)` |
| a region tick | run something main-thread-only (no world position) | `executeOnMainThread(work)` |
| a region tick | run main-thread code that touches a position | `executeOnMainThread(level, pos, work)` |
| main thread (event, packet, command) | read or write the world near a position | `leaseRegion(level, pos, radius)` first |
| anywhere | change state every region reads (global cache rebuild, all-entity scan) | `executeGlobally(work)` |
| mod init / data | an entity or block entity type whose whole tick is unsafe | the `tessellate:main_thread` tag |

All calls are static methods on `org.texboobcat.tessellate.api.TessellateApi`.

| method | behavior |
| --- | --- |
| `ownsCurrentRegion(level, pos)` / `(level, chunkPos)` / `(entity)` / `(level, center, radiusBlocks)` | `true` if the current call may touch that position (or every chunk in the radius). On the main thread outside a region scope it is `false` while Tessellate manages the level. |
| `requireCurrentRegion(level, pos)` | throws unless owned; on the main thread it leases instead and passes |
| `leaseRegion(level, pos, radiusBlocks)` | main thread only: waits until no region is ticking that area. Lasts until the current main-thread task returns. |
| `executeOnRegion(level, pos, work)` | inline if owned, otherwise queued for the owner's next tick (no latency bound; FIFO per region; unowned positions run on the main thread) |
| `executeOnMainThread(work)` | always queued, runs after the calling region's tick; does not wait for other regions |
| `executeOnMainThread(level, pos, work)` | as above, and leases `pos` before running |
| `executeOnEntity(entity, work)` | runs `work` with the entity in whichever region owns it, following it across regions; skipped if the entity is removed |
| `supplyOnRegion(level, pos, supplier)` / `supplyOnMainThread(supplier)` / `supplyOnMainThread(level, pos, supplier)` | the same as the execute calls, returning a `CompletableFuture`; see [Getting a result back](#getting-a-result-back) |
| `executeGlobally(work)` | queued; runs on the main thread once every region in every level is idle. Pauses all parallel ticking until it runs, so not per tick. |
| `isParallelTickingActive()` | whether regions are ticking in parallel right now; query each time, it turns false after a fallback |
| `isWorkerThread()` / `isRegionThread()` | on a Tessellate worker / inside a region ownership scope (the main thread also enters scopes when it drains region work serially) |
| `requiresMainThreadEntityTick(type)` / `requiresMainThreadBlockEntityTick(type)` | whether a type is forced onto the main thread, from any source |
| `registerMainThreadEntityId(id)` / `registerMainThreadBlockEntityId(id)` | force a type onto the main thread by id; safe at any time |
| `registerMainThreadEntity(type)` / `registerMainThreadBlockEntity(type)` | same with a bound type object |
| `apiVersion()` | `2` for this API (see [Depending on Tessellate](#depending-on-tessellate) for what each version added) |

Work that runs inline throws to the caller like a direct call. Queued work never does: its exceptions
are logged. The supply calls never throw for the supplier, inline or queued: they complete the
future exceptionally.

## Recipes

### Global state shared between regions

A static map, list or counter that entity or block entity ticks write to is the most common
problem. Swapping in `ConcurrentHashMap` fixes single-key access, but not check-then-act
(`if (!map.containsKey(k)) map.put(k, v)`), iteration while another thread writes, or invariants
spanning two fields. Use the atomic methods (`computeIfAbsent`, `merge`), a lock around the whole
invariant, immutable snapshots that are swapped as a whole, or per-region/per-level state.

### Block entities talking to neighbors

Pipes, cables and multiblocks look at neighboring positions. Regions are separated by a gap, so
direct neighbors are almost always in the same region, but not when a neighbor is unowned or the
multiblock is large:

```java
if (TessellateApi.ownsCurrentRegion(level, neighborPos)) {
    pushInto(level.getBlockEntity(neighborPos));
} else {
    TessellateApi.executeOnRegion(level, neighborPos, () -> pushInto(level.getBlockEntity(neighborPos)));
}
```

For a multiblock, check the whole footprint once with
`ownsCurrentRegion(level, controllerPos, radiusBlocks)`.

### Main-thread code touching the world

Server-tick events, custom packet handlers, commands and timers run on the main thread while
regions may be ticking. Lease the area before touching entities or block entities there:

```java
// e.g. in a ServerTickEvent.Post / END_SERVER_TICK handler
TessellateApi.leaseRegion(level, machinePos, 0);
MyMachine machine = (MyMachine) level.getBlockEntity(machinePos);
machine.applyPendingUpgrades();
```

The lease only waits for the regions that own that area; others keep running. A lease ends when
the current main-thread task returns, so lease again in the next event instead of caching it.
`leaseRegion` throws on a worker or any thread other than the server thread.

### Something that touches everything

Iterating every entity in a level, rebuilding a structure every region reads, or changing
per-level state that all regions use: queue it with `executeGlobally`. It runs once all regions are
idle and holds them until it finishes, so keep it to rare events such as a reload or config change.

### Entities found by UUID

`level.getEntity(uuid)` is safe to call from a worker, but the entity it returns may belong to
another region. Read nothing you rely on from it and do not mutate it directly; hand the action to
whichever region owns it with `executeOnEntity`. It runs inline when you already own the entity,
follows it if it crosses into another region before the work runs, and skips it if it was removed:

```java
Entity target = level.getEntity(targetId);
if (target != null) {
    TessellateApi.executeOnEntity(target, entity -> entity.hurt(source, amount));
}
```

### Getting a result back

`supplyOnRegion(level, pos, supplier)` and `supplyOnMainThread(...)` return a `CompletableFuture`.
Never call `join()` or `get()` on it from the main thread or a region: the work may need that very
thread, and the wait deadlocks. Dependent stages run on the thread that completed the future, which
is the other region or the main thread, not yours, so hand the result back to your own position:

```java
TessellateApi.supplyOnRegion(level, remotePos, () -> readRemoteState(level, remotePos))
    .thenAccept(state -> TessellateApi.executeOnRegion(level, myPos, () -> applyRemoteState(state)));
```

The future completes exceptionally if the supplier throws, and never completes if the server
stops before the work runs.

### SavedData and other per-level singletons

Tessellate serializes `DimensionDataStorage.computeIfAbsent`, so getting the instance is safe. The
fields inside your `SavedData` are yours: if region ticks write them, make the writes thread-safe
or send them through `executeOnMainThread`. `setDirty()` alone is safe.

### Scheduled ticks

`level.scheduleTick(pos, ...)` for a position in another region forces a serial fallback
(`scheduled_tick_cross_region`). Schedule inside your own region, or schedule from the owner:

```java
TessellateApi.executeOnRegion(level, otherPos, () -> level.scheduleTick(otherPos, block, delay));
```

### Chunks on workers

Never load or generate chunks from a region tick. A worker that asks for an unloaded chunk
forces a serial fallback (`unloaded_chunk`). Read with
`level.getChunkSource().getChunkNow(x, z)` (returns `null` if not loaded) and skip or defer the work
if it is not there. Ownership does not imply the chunk is loaded.

### When the whole tick is unsafe

If an entity or block entity tick cannot be made thread-safe, declare its type main-thread-only.
It then ticks on the server thread after waiting for every region, so it costs parallelism for the
whole server; use it as a fallback, not the first fix.

The tag needs no code dependency on Tessellate. Add it to your mod's resources:

`data/tessellate/tags/entity_type/main_thread.json`
```json
{ "values": [ { "id": "mymod:my_entity", "required": false } ] }
```

`data/tessellate/tags/block_entity_type/main_thread.json`
```json
{ "values": [ { "id": "mymod:my_machine", "required": false } ] }
```

`"required": false` keeps the tag loading if the id is missing. Server owners can do the same with
a datapack. With a code dependency, `registerMainThreadEntityId`/`registerMainThreadBlockEntityId`
work at any time, including the NeoForge mod constructor. The non-id variants need a bound type
object, which on NeoForge is not available until `FMLCommonSetupEvent`.

## Depending on Tessellate

Make Tessellate an optional dependency and keep every reference to its classes inside one class
that is only loaded when Tessellate is present.

`build.gradle` (once Tessellate is published to a Maven repository you add to `repositories`):

```groovy
// Fabric (Loom): the published jar is intermediary-mapped
modCompileOnly "org.texboobcat:tessellate-fabric:${tessellate_version}"
// NeoForge
compileOnly "org.texboobcat:tessellate-neoforge:${tessellate_version}"
// Architectury common module
modCompileOnly "org.texboobcat:tessellate-common:${tessellate_version}"
```

The shim:

```java
public final class TessellateCompat {
    private TessellateCompat() {}

    public static void init() {
        TessellateApi.registerMainThreadEntityId(ResourceLocation.fromNamespaceAndPath("mymod", "my_entity"));
    }

    public static void runOnOwner(ServerLevel level, BlockPos pos, Runnable work) {
        TessellateApi.executeOnRegion(level, pos, work);
    }
}
```

Callers check first, so the shim class never loads without Tessellate:

```java
boolean tessellate = FabricLoader.getInstance().isModLoaded("tessellate"); // Fabric
boolean tessellate = ModList.get().isLoaded("tessellate");                 // NeoForge

if (tessellate) {
    TessellateCompat.runOnOwner(level, pos, work);
} else {
    work.run();
}
```

`executeOnRegion` called from code that already owns the position runs the work inline, so the
shim costs nothing in the common case.

To check for calls newer than the oldest Tessellate you support, compare
`TessellateApi.apiVersion()` (a method, so it is not inlined at compile time) before calling them.
`apiVersion()` itself arrived with version 2, so Tessellate 1.2.13 and older have only the version 1
calls and no way to ask; set a minimum Tessellate version in your dependency declaration instead.

| version | added |
| --- | --- |
| 1 | `registerMainThreadEntity`/`BlockEntity`, `requiresMainThread*Tick`, `isRegionThread`, `ownsCurrentRegion(level, pos)`, `requireCurrentRegion`, `executeOnRegion`, `executeOnMainThread` |
| 2 | id registration, `leaseRegion`, `executeGlobally`, `executeOnEntity`, `supplyOnRegion`, `supplyOnMainThread`, the `ChunkPos`/`Entity`/radius `ownsCurrentRegion` overloads, `isParallelTickingActive`, `isWorkerThread`, `apiVersion` |

Declare the dependency as optional:

`fabric.mod.json`
```json
"suggests": { "tessellate": "*" }
```

`META-INF/neoforge.mods.toml`
```toml
[[dependencies.mymod]]
modId = "tessellate"
type = "optional"
# the first Tessellate release with the calls you use; 1.2.13 and older have only API version 1
versionRange = "[1.2.14,)"
ordering = "NONE"
side = "BOTH"
```

## Testing against Tessellate

### Dev mode

`guard.devMode` in `config/tessellate-common.toml` defaults to on in a development environment
(Fabric `-Dfabric.development=true`, NeoForge non-production launch) and off in production. In dev
mode:

- a region writing a block in a chunk another region owns throws `RegionViolationException` naming
  the calling frame, instead of racing silently;
- a serial fallback logs the stack of the call that caused it;
- compatibility reports are not uploaded;
- `/tessellate fallback reset` re-enables parallel ticking after a fallback, without a restart.
  It never overrides mods listed in `compatibility.forceSerialMods` or forced by remote rules.

### Commands

- `/tessellate compat`: whether parallel ticking is active and, if not, why; the configured
  `compatibility.forceSerialMods`; and every main-thread type with where it came from (`API`
  with the registering class, `CONFIG`, `REMOTE` rule, or `TAG`).
- `/tessellate violations`: ownership violations recorded so far.
- `/tessellate regions`: which chunks belong to which region.

### Fallback reason codes

When Tessellate cannot prove an operation is safe it drops to serial ticking for the rest of the
session and logs the suspected mod and frame. The reason code tells you what happened:

| code | cause | fix |
| --- | --- | --- |
| `worker_exception` | an exception escaped a region tick | the logged stack trace; usually unsynchronized shared state |
| `unloaded_chunk` | a region tick asked for a chunk that is not loaded | read with `getChunkNow` and skip when `null` |
| `scheduled_tick_cross_region` | a region scheduled a tick in another region | schedule through `executeOnRegion` |
| `scheduled_tick_global_count` | a region asked for the level-wide scheduled-tick count | avoid it on workers, or ask on the main thread |
| `unknown_safety_check` | another ownership check failed | the logged frame names the call |

Parallel natural spawning has its own fallback with the same codes; `/tessellate compat` shows both.

### Failure data from servers

Servers that have not opted out send structured failure reports. The aggregated, anonymized data
is queryable through a read-only MCP server; see [mcp.md](mcp.md) for how to connect an MCP client
and look up failures attributed to your mod.

# Tessellate

Tessellate is a performance mod for Minecraft 1.21.1 servers on NeoForge. It splits the
loaded world into regions that are too far apart to affect each other within one tick, and ticks
those regions on separate threads. When one region takes too long, Tessellate can slow that region
down instead of the whole server.

Download it from [CurseForge](https://www.curseforge.com/minecraft/mc-mods/tessellate). For help,
use the [Tessellate Discord](https://discord.gg/dPY6zmHtr5).

> [!IMPORTANT]
> Fabric support has been dropped, AI was not used in the development of the mod beyond the extent of automated testing to ensure compatibility with other mods, crashes, and performance benchmarking as replacing rendering is very technically challenging and requires a lot of linear algebra and some calc 3 vector math any of which if wrong would cause incorrect rendering, and crashes. Fabric discord is toxic, they yap about everything but clearly ai generated uis are ignored. If you want Fabric support, you can fork the repo, revert the commit tagged above, and release it yourself. The MIT license allows it, just keep the license notice in there.
>
> My other mods will also drop fabric support later this took no code changes to do so.
>
> To read the write up, go to the [CurseForge page of Better2D](https://www.curseforge.com/minecraft/mc-mods/better2d).

## When it helps

Tessellate helps when players or force-loaded areas are spread out across the world. A single dense
base, mob farm or machine cluster is one region, and one region runs on one thread, so that load is
not split up.

| Situation | What Tessellate does |
| --- | --- |
| Several distant bases are busy | Ticks their regions at the same time |
| One region goes over the tick budget | Lowers that region's tick rate only |
| Two regions get close enough to interact | Merges them before their next tick |
| A region touches state that is not safe to share | Switches to serial ticking for the rest of the session |

It does not replace single-thread optimizations such as [Lithium](https://modrinth.com/mod/lithium),
and it can run alongside them.

## Benchmark

Four force-loaded regions 2,048 blocks apart, each with 1,200 zombies (4,800 in total), with the
same nine mods installed in both modes. Only `parallelTicking` changed between modes. The arms ran in
ABBA order and the server restarted before each arm.

```mermaid
xychart-beta
    title "Median global tick time"
    x-axis ["Serial", "Parallel"]
    y-axis "MSPT - lower is better" 0 --> 45
    bar [40.55, 15.75]
```

Parallel ticking lowered the median MSPT from 40.55 ms to 15.75 ms and the 95th percentile from
50.80 ms to 19.05 ms. All four regions held 20 TPS in both parallel arms. In the serial arms the
regions had to share one thread, so adaptive throttling slowed some of them.

| Mode, median of two arms | Median MSPT | Median p95 | Regions at 20 TPS | Slowest region |
| --- | ---: | ---: | ---: | ---: |
| Serial | 40.55 ms | 50.80 ms | 0/4 and 1/4 | 10.0-10.6 TPS |
| Parallel | 15.75 ms | 19.05 ms | 4/4 in both arms | 20.0 TPS |

<details>
<summary>Arms and setup</summary>

| Arm | Median MSPT | Median p95 | Regions at 20 TPS | Slowest region |
| --- | ---: | ---: | ---: | ---: |
| Serial A | 40.1 ms | 50.8 ms | 0/4 | 10.0 TPS |
| Parallel A | 15.1 ms | 18.8 ms | 4/4 | 20.0 TPS |
| Parallel B | 16.4 ms | 19.3 ms | 4/4 | 20.0 TPS |
| Serial B | 41.0 ms | 50.8 ms | 1/4 | 10.6 TPS |

- Hardware: Intel Core Ultra 7 255H, 16 cores, Java 21.
- Mods: Minecraft 1.21.1, NeoForge 21.1.248, Lithium 0.15.4, C2ME 0.4.0-alpha.0.120, Mekanism and
  Mekanism Generators 10.7.19.85, Naturalist 2.0.3, Citadel 2.7.1, Friends & Foes 4.0.27,
  Resourceful Lib 3.0.12 and ScalableLux 0.3.0-alpha.0.8.
- Each arm dropped two 8-second warmup windows and took the median of five 8-second samples.
- Both modes used adaptive throttling and `asyncRegionLoops=false`, so that `tick query` included
  the time spent waiting for workers. With async loops on, the default, the main thread does not
  wait for workers every tick, and its MSPT is not comparable.
- Each region's TPS was read from the age of an item entity in it.
- Every arm checked the entity count, that the regions were separate, the execution mode, that the
  boundary queues were drained and that no boundary operation failed. Parallel arms also checked
  that at least two workers overlapped.

To run the same sequence:

```bash
bash tools/ab_parallel.sh 4 1200
```

</details>

The benchmark was set up with several separate regions, the case Tessellate is built for. Servers
with a different mix of mobs, machines and mods will see different results, and a single busy
region still runs on one thread.

## How it works

```mermaid
flowchart LR
    L[Loaded chunks] --> M[Region map]
    M --> A[Region A worker]
    M --> B[Region B worker]
    M --> C[Region C worker]
    A --> Q[Main-thread commits]
    B --> Q
    C --> Q
    Q --> N[Packets, lifecycle, saves]
```

Each worker ticks the contents of its own region. Anything that changes state shared by the whole
level or server is queued and applied on the main thread.

### Regions

Tessellate divides the loaded world into sections of 4x4 chunks. Entity-ticking sections within 2
sections of each other join the same region, and a region ticks as one unit. Two separate regions
are therefore at least 128 blocks apart, which is more than anything can reach in one tick.

The map updates as chunks load and unload. `/tessellate regions` shows it.

### Regional TPS

Tessellate measures how long each region takes every tick. When the server is about to go over its
tick-time target, the most expensive region is slowed, no further than needed. At a rate of 25%,
that region runs at 5 TPS while the others stay at 20.

Running the whole region on every fourth tick would give the same average rate, but every fourth
tick would be long:

| | whole region every 4th tick | 1/4 of the region every tick |
| --- | --- | --- |
| TPS of another region | 19.6 | 20.0 |
| MSPT, mean | 20.5 ms | 23.7 ms |
| MSPT, 95th percentile | 210.9 ms | 32.9 ms |

So Tessellate ticks a quarter of the region's entities on each tick instead. Each entity still runs
at 5 TPS. Which slice an entity or block is in depends on its ID or position, so the same mob or
hopper stays in the same slice.

The throttle looks at the whole tick. Chunk loading, networking and block entities outside regions
all take time that regions cannot control, so the region budget is what is left under
`targetTickMillis`. If the server holds 20 TPS, nothing is throttled.

### Parallel ticking

Separate regions cannot interact within a tick, so they can run on different threads. The work is
in the state they share:

- Entity storage is split into shards by grid cell. The shard depends only on a section's
  coordinates, so regions merging or splitting moves no entities between shards.
- Entity add and remove callbacks run on the main thread. An entity entering or leaving a chunk
  section updates entity tracking, the player list, mob navigation, dragon parts, game-event
  listeners and the mod event bus. Workers queue these callbacks and the main thread runs them.
- Each region has its own scheduled ticks: a vanilla `LevelTicks` child that chunks move between when
  regions merge or split. A tick scheduled in another region is handed to that region.
- Each region has its own ordered queue of block events. Their callbacks run on the region's worker.
  The resulting packets, sounds and other effects are sent from the main thread.

| Work | On the region worker | On the main thread |
| --- | --- | --- |
| Scheduled block and fluid ticks | the region's own `LevelTicks` child | ticks scheduled in another region go to that region |
| Chunk and random ticks | ticking, with per-thread random state | chunk and player broadcasts, packets |
| Entity ticks | the entity's tick | adding and removing entities, lifecycle callbacks |
| Teleports and dimension changes | the request | the move, once the source region is idle |
| Block entity ticks | the block entity's tick | registering new tickers and block entities |
| Block events | the callbacks, in order | packets, sounds and other effects |
| Natural spawning | spawn searches, from one snapshot, with atomic mob cap reservations | adding the entities, vanilla spawn state |
| Custom spawners and other mod callbacks | none | all of it |
| Commands | none | all of it, once every region is idle and queued work is drained |
| Autosave and chunk unload | none while the region is ticking | busy autosaves retry; direct saves wait for the region |
| Explicit saves and shutdown | none | all of it, once every region is idle |
| Regions merging or splitting | none while affected regions are ticking | waits for them, drains their queues, then updates the map |

`/tessellate phases` shows, for each row of that table, how much work was queued, replayed or run
directly, how much is pending, the main-thread time, failures and the last region it came from.

With `asyncRegionLoops=true`, the default, a slow region does not hold up the server. A region the
main thread has no use for runs on until it is done and misses its own next ticks. A region with
players has to stand still for a moment in every server tick, so that the main thread can handle
those players. If it is not done by then, it stops after the entity, block entity or block it is at
and goes on from there in the next server tick. Its mobs, redstone and hoppers fall behind together,
so circuits keep their timing, while its players, whatever they ride and all other regions keep ticking
at 20 TPS. With more slow regions than worker threads, those with players in them go first.

A single entity or block entity cannot be stopped halfway. One that takes longer than the rest of the
server tick all by itself still holds up the server.

Packets, chunk loading and unloading, entity loading, entity searches and saves wait only for the
regions they can affect; commands wait for all of them. Block entities just outside a busy region
skip that tick with it, and the region starts its next tick once they have had their turn. Between
two regions that both keep overrunning, that can hold either of them back for up to 20 ticks at a time.

Tessellate does not need C2ME. Vanilla takes a snapshot of an unloading chunk on the main thread and
writes it to disk on another thread; with C2ME installed, C2ME's workers can also serialize that
snapshot. Autosaves of loaded chunks are serialized on the main thread when it has time to spare,
and do not wait for a busy region.

### Testing

| Check | Result |
| --- | --- |
| JVM tests | pass on every build |
| GameTests, Tessellate alone, NeoForge and Fabric | pass on every build |
| Scheduled ticks | 30 minutes, 422 region rebuilds, up to 5 workers at once, no failures or leftover work |
| Block events | 30 minutes, 1,001,984 callbacks, up to 4 workers at once, packets sent from the main thread |
| Natural spawning | three parallel runs with workers overlapping, global and per-region caps held |
| Queued writes | 6,947 level writes and 2,592 entity callbacks replayed, none lost or repeated |
| Save and unload with the full mod set | 1,200 entities unloaded and reloaded with 49 chunks, all present |
| Main-thread queues | 8,519 queued operations, none left pending |

These checks cover the workloads listed. They do not show that every mod's code is thread-safe,
which is why the serial fallback exists.

## The trade-off

When a region is throttled, everything in it runs slower: mobs move more slowly, farms produce less
and hoppers move fewer items. Tessellate cannot tell a lag machine from a busy base and will slow
either one.

With `regions.adaptiveThrottling = false` a region is no longer slowed ahead of time, but one that
cannot finish in time still falls behind. If you would rather have the whole server drop below 20 TPS
than slow one area, set `regions.asyncRegionLoops = false` as well. Regions are still tracked and
`/tessellate regions` still works.

## Configuration

The config file is `config/tessellate-common.toml`.

| Option | Default | Description |
| --- | --- | --- |
| `regions.enabled` | `true` | Region tracking. Off turns the mod off. |
| `regions.adaptiveThrottling` | `true` | Regional TPS, described above. |
| `regions.budgetMillis` | `25.0` | Smallest share of the tick kept for regions. A slow region runs at least this long before it is stopped. |
| `regions.targetTickMillis` | `45.0` | Tick time the throttle aims for, and by which a slow region has to let the server go on. Raise it to throttle later. |
| `regions.maxTickDivisor` | `16` | Slowest a region can run (16 is 1.25 TPS). |
| `regions.minThrottleMillis` | `2.0` | Regions faster than this are never slowed. |
| `regions.sectionShift` | `2` | Section size as a power of two, in chunks (2 is 4x4 chunks). |
| `regions.mergeRadius` | `2` | Sections within this many sections of each other join one region. At least 7 with `sectionShift` 0 and 4 with 1. |
| `regions.parallelTicking` | `true` | Tick regions on worker threads. |
| `regions.workerThreads` | `0` | Worker threads. 0 means the number of processors minus 2. |
| `regions.asyncRegionLoops` | `true` | Let a region's tick take longer than one server tick. Off, the whole server waits for the slowest region. |
| `regions.directWorkerChunkReads` | `true` | Read loaded chunks on workers directly, without other mods' chunk-load hooks. |
| `regions.parallelNaturalSpawning` | `true` | Run each region's spawn searches on its worker. |
| `regions.parallelEntityTracking` | `true` | Check which players see which entities, and send entity changes, on workers. |
| `regions.shardEntityStorage` | `true` | Split entity storage by grid cell. Needed for `parallelTicking`. |
| `regions.scopedScheduledTicks` | `true` | One block and fluid tick scheduler per region. Off uses a single serial one. |
| `regions.scopedBlockEvents` | `true` | One block event queue per region. Off uses a single serial one. |
| `compatibility.mainThreadEntities` | `["creaturefeature:toadstool"]` | Entity types that always tick on the main thread. |
| `compatibility.mainThreadBlockEntities` | `[]` | Block entity types that always tick on the main thread. |
| `compatibility.serializeEntityTicks` | `false` | Never run two entity ticks at once, while keeping the rest parallel. |
| `compatibility.forceSerialMods` | `[]` | Mod IDs that turn off parallel ticking when loaded. |
| `compatibility.rulesEndpoint` | Tessellate's rules table | Where compatibility rules are downloaded from. Blank turns them off. |
| `compatibility.rulesApiKey` | public key | Read-only key for the rules table. |
| `compatibility.reportEndpoint` | Tessellate's report service | Where failure reports are sent. Blank turns them off. |
| `compatibility.reportApiKey` | public key | Key for the report service. Blank turns reports off. |
| `guard.devMode` | `true` in a development environment | For mod authors: cross-region block writes throw, fallbacks log a stack trace, reports are not sent and `/tessellate fallback reset` works. |
| `guard.strict` | `false` | Tessellate's own ownership checks throw instead of logging. Leave off on a live server. |
| `guard.diagnoseEntitySectionRaces` | `false` | Log main-thread code that changes entity storage while a region is ticking. |
| `guard.logRegionChanges` | `false` | Log every region created, merged, split or removed. Very verbose. |

To go back to ticking regions one at a time while looking for a mod conflict:

```toml
parallelTicking = false
asyncRegionLoops = false
```

### Failure reports and compatibility rules

When parallel ticking fails, Tessellate logs the suspected mod and code location and switches to
serial ticking. By default it also sends a report: the loader, game and mod versions, the failure
type, the entity or block entity type if known, one suspected stack frame and the list of loaded
mods. Reports do not include logs, server addresses, world names or player data. To opt out, set
`compatibility.reportEndpoint` and `compatibility.reportApiKey` to `""`. If the report service is
down, the failed upload is logged and nothing else happens.

At startup Tessellate downloads compatibility rules and applies those that match a loaded mod,
loader and version. A rule can only reduce parallel work: tick an entity or block entity type on the main thread,
serialize entity ticks, turn off parallel spawning or force serial ticking. Reports never create
rules; a maintainer adds them after reviewing reports. Set `compatibility.rulesEndpoint = ""` to
turn rules off. Reports and rules can be turned off separately.

Use `compatibility.forceSerialMods` only when a failure cannot be narrowed down to an entity or
block entity type.

Running your own report service and managing rules are covered in
[docs/compatibility-reports.md](docs/compatibility-reports.md).

### Commands

- `/tessellate regions`: the region map, each region's cost and tick rate, and the execution mode.
- `/tessellate phases`: work per boundary on workers and the main thread, time, overlap, time waited for regions,
  failures and queue depth.
- `/tessellate violations`: thread-ownership violations recorded so far. Normally empty.
- `/tessellate visualize`: shows region borders in the world. `T#` is the worker that last ran the
  region.
- `/tessellate compat`: whether parallel ticking is on and, if not, why; `forceSerialMods`; each
  main-thread entity and block entity type and where it came from; and the patches applied to other
  mods.
- `/tessellate fallback reset`: turn parallel ticking back on after a fallback. Only with
  `guard.devMode`, and never for mods in `forceSerialMods`.

## Other mods

Tessellate has been tested with:

- NeoForge and no other mods
- Lithium 0.15.4, Mekanism and Mekanism Generators 10.7.19.85, Naturalist 2.0.3, Citadel 2.7.1,
  Friends & Foes 4.0.27, Resourceful Lib 3.0.12 and ScalableLux 0.3.0-alpha.0.8
- the same set with C2ME 0.4.0-alpha.0.120

With these, entity queries returned the same results with sharded storage on and off (25 spatial
queries), and block entities and scheduled ticks ran with no ownership violations or fallbacks.

When Lithium is installed, Tessellate turns off Lithium's `alloc.chunk_random`,
`entity.inactive_navigations` and `experimental.entity.block_caching` mixins through Lithium's mod override
metadata, because they keep state that region threads would share. Tessellate's per-thread random
state and its own path-type cache cover the first two; with the third off, entities use Lithium's
regular collision path. Tessellate also serializes Lithium's world-border listener registration,
which region block entities can call at the same time.

Some mods are patched from Tessellate's side when there is no upstream fix. Sable 1.0.4 to 2.0.7, on
Fabric and NeoForge, is patched as its classes load, so that its sub-levels can tick in parallel, and
Create 6.0.10 on NeoForge, so that its machines and networks can.
Jade, Lithostitched, Simple Voice Chat, Hunger Strike, FastSuite, Quark, Lithium, Immersive Engineering,
Applied Energistics 2, Ender IO, Modonomicon, Mowzie's Mobs, Ars Nouveau, Iron's Spells 'n
Spellbooks, Curios, Create Aeronautics, Modern Industrialization and Immersive Portals have small mixin fixes for the releases they were checked against.
`/tessellate compat` lists each patch and whether it applied. Collections that Naturalist and
ServerCore add to Minecraft's classes are replaced as well. See
[docs/compat-patches.md](docs/compat-patches.md).

### For mod authors

[docs/supporting-tessellate.md](docs/supporting-tessellate.md) covers the threading model, the API,
common fixes and how to depend on Tessellate optionally. The simplest change needs no dependency: an
entity type whose tick cannot run off the main thread can be added to the
`data/tessellate/tags/entity_type/main_thread.json` tag (or `block_entity_type/main_thread.json`):

```json
{ "values": [ { "id": "mymod:my_entity", "required": false } ] }
```

That ticks every entity of that type on the main thread after waiting for all regions, so it is
better to fix the shared state where possible. The guide explains how.

Failure reports from servers can be queried through a read-only MCP server; see
[docs/mcp.md](docs/mcp.md).

## Limitations

- Tessellate protects the shared state it knows about. A mod with its own unsynchronized global
  state can still race.
- A command or `#minecraft:tick` function can touch any region, so it waits until every region is
  idle. A datapack with a tick function makes every tick wait for all regions. The regions still
  tick in parallel with each other.
- With C2ME 0.4.0-alpha.0.120 installed, the benchmarks, save and unload, restart and shutdown tests
  pass. Its natural spawning GameTest fails in both serial and parallel mode, so it is not counted.
- The benchmark numbers come from one machine and one synthetic setup. For a load closer to a real
  server, run `./gradlew :neoforge:runBenchmark`: players in villages, crowded farms and storage
  rooms, and one who explores. It needs an accepted `run/benchmark/eula.txt` and a new world, so
  delete `run/benchmark/world` between runs. To compare two runs, set the same `level-seed` in
  `run/benchmark/server.properties`.

## Building

```
./gradlew build          # requires JDK 21
./gradlew runServer      # dev server, RCON on 25585
python tools/bench_isolation.py --mobs 6000
python tools/bench_parallel.py --areas 4 --mobs 1200
python tools/verify_blockevents.py --soak-seconds 1800
```

The benchmark scripts read the RCON password from `TESSELLATE_RCON_PASSWORD`. Set `rcon.password` in
the dev server's `server.properties` to the same value.

# Compatibility patches for other mods

Tessellate can change another mod's bytecode as its classes load. This is for mods that are not safe
on region threads and cannot be fixed upstream. The patches ship inside Tessellate, run on Fabric and
NeoForge, and do nothing unless the target mod is installed. Sable is the first mod patched this way
([issue #31](https://github.com/ColinVaughn/Tessellate/issues/31)); see [Sable](#sable).

A patch has to be checked against every new release of the mod it patches. When the other mod will
take a fix, that is better.

This page covers how the system works, how to add a mod, a patch or a release, and the Sable
patches.

## How it works

Tessellate's `tessellate.compat.mixins.json` has a mixin config plugin, `CompatPatchPlugin`. On both
loaders, Mixin calls the plugin's `postApply` with each target class as an ASM `ClassNode`, after
mixins are applied and before the class is defined. The plugin runs the patches for that class there.
No coremod is needed.

```
 tessellate.compat.mixins.json ──plugin──▶ CompatPatchPlugin
        │                                     │ onLoad: which patched mods are installed, which
        │                                     │         versions, which patches are disabled
        ▼                                     │
 <Mod>AnchorMixin (@Pseudo, empty)            │ shouldApplyMixin: @CompatMixin mod + version check
   targets every patched class                │
        │  Mixin applies it as each           ▼
        └─ target class loads ─────────▶ postApply(ClassNode)
                                              │ runs every ClassPatch for that class:
                                              │   stage ops ─▶ all fit? ─▶ commit edits
                                              │                 └─ no ─▶ class untouched
                                              ▼
                                         PatchLedger ─▶ startup log, /tessellate compat,
                                                        compatibility reports
```

| Class | Purpose |
| --- | --- |
| `ClassPatch` | One patch: id, mod, version range, target class and operations. |
| `PatchOp` | One edit. See [Operations](#operations). |
| `MethodQuery` | Finds methods by name, by the Minecraft method they override, or by argument types. |
| `Expect` | How many matches an operation needs. Any other count fails the patch. |
| `SymbolTable`, `Sym` | Minecraft names for the running loader. See [Minecraft names](#minecraft-names). |
| `CompatModule` | One supported mod: id, audited versions, patches, anchor mixin and runtime hooks. |
| `CompatModules` | The list of modules. |
| `RuntimeHooks` | Installs a module's runtime hooks and records them in the ledger. |
| `CompatPatchPlugin` | The mixin plugin that checks versions and runs the patches. |
| `CompatMixin` | Annotation for a compat mixin, with its mod, versions and any version prefix. |
| `PatchLedger` | The status of every patch in this session. |
| `WorkerChunkResolver` | Public API for mods that keep chunks outside the chunk map. |

### Minecraft names

Minecraft's names differ between loaders. The method `Level.getChunk` is
`net/minecraft/world/level/Level.getChunk` on NeoForge and in development, and
`net/minecraft/class_1937.method_8497` in a Fabric install. A patch that names it directly works on
one loader only.

Patches take Minecraft names from a symbol class instead. A symbol class is ordinary Java that is
never loaded. Each static method makes one call, and that call is the symbol:

```java
static Object levelGetChunk(Level level) {
    return level.getChunk(0, 0);
}
```

The compiler checks the call, and Loom remaps the class with the rest of the jar. At runtime
`SymbolTable` reads the class file as a resource and takes the name from the call, so
`Sym.of(SableSymbols.TABLE, "levelGetChunk")` gives the right name on either loader. The target
mod's own class and method names are not remapped, and patches name them directly.

### Mod updates

Patches are written to keep working when the target mod changes:

- An operation matches what the code does, not where it is. A call redirect replaces every
  matching call in the class, in whichever method it is. Methods are found by name and argument
  types, never by a full descriptor. If the redirect finds a call it cannot reach, such as a method
  reference or a call inside a lambda the query does not cover, the patch fails.
- A patch applies completely or not at all. Each operation stages its edits and checks its
  `Expect` count first. If any operation does not fit, nothing is changed, the patch is recorded as
  failed, and the game runs that class unpatched. A custom edit that throws is undone with the rest.
- Each patch and compat mixin has a version range. Outside it, the patch is skipped and shown as
  `unsupported version`. An excluded upper bound also excludes its pre-releases: `[1.0,2.0)` does
  not contain `2.0.0-beta.1`. A version such as `1.21.1-3.0.0` (Minecraft's version, then the
  mod's) is only in the range `*`, unless a compat mixin names the prefix with
  `@CompatMixin(versionPrefix = "1.21.1-")`: the prefix is removed before the range is checked,
  and a version without it is unsupported.
- The audit checks every patch and compat mixin against the real releases. See
  [The audit](#the-audit).

### The audit

`./gradlew compatAudit` checks every patch and compat mixin against every mod release listed in
`common/src/test/resources/compat-audit.txt`. For each release it:

1. downloads the jar from Modrinth's Maven repository,
2. applies the patches to its class files, including those in nested jars,
3. verifies the patched classes the way the JVM does when it loads them,
4. for Fabric releases, repeats this with the symbol tables from Tessellate's Fabric jar,
5. checks each compat mixin for the mod against its class files, as Mixin would apply it. For
   Fabric releases it checks the mixin as Tessellate's Fabric jar ships it.

The mixin check covers what a release can break:
- the target classes are there;
- each `@Shadow` field is in the target, or is added to it by one of the mod's own mixins that
  applies first, with the same `static`, `@Final` and type;
- a final field the mixin writes is `@Mutable`;
- each injector finds its methods and at least one injection point;
- handler arguments and return types fit;
- each implicit `@Local` matches exactly one local at the injection point.

It models only the features the compat mixins use: `@Inject` and `@WrapOperation`; `@At` `HEAD`,
`TAIL`, `RETURN` and `INVOKE`; `@Local`, `@Coerce`, `@Shadow`, `@Final` and `@Mutable`. A mixin
that uses anything else fails the audit until `MixinAudit` learns it.

Types are looked up in the release's own classes, Minecraft's and the JDK's, without loading
anything. For Fabric, Minecraft types are looked up by their intermediary names. A type found in
none of these is assumed to fit and listed after the results.

The audit runs in CI as its own job. A patch or mixin that fails on a listed release in its range
fails the job, and so does one listed as `expect-fail` that starts to apply.

## Supporting another mod

Each patched mod is one `CompatModule`, listed in `CompatModules`. The plugin takes each module's
patches and anchor mixin from that list, and `CompatRuntime` installs its runtime hooks when the
mod is loaded. `PatchRegistry` checks the list when it loads: one module per mod, unique patch and
hook ids that start with `<mod>.`, and every patch in its module's mod and version range.
`ExampleModule` in the tests is a template.

1. In a new `compat/<mod>` package, add `<Mod>Patches`: the mod id, `VERSIONS` (the audited
   releases), the target class names as string constants, and the list of `ClassPatch`es.
2. Add `<Mod>Symbols` and `<Mod>Hooks` for what the patches call. See
   [Adding a patch](#adding-a-patch).
3. If something has to happen at startup, such as registering a `WorkerChunkResolver`, put it in
   `<Mod>Compat` as a static method that returns a description of what it did and throws if the
   mod lacks the API. A `ReflectiveOperationException`, `LinkageError` or `RuntimeException` is
   recorded as a failed hook and startup continues. Other errors, such as `AssertionError`, are
   bugs and are not caught.
4. Add `<Mod>Module implements CompatModule` with `modId`, `name`, `versions`, `patches`, the
   anchor mixin's binary name as a string, and `runtimeHooks`. Each `RuntimeHook`'s installer is a
   lambda that makes one static call into `<Mod>Compat`. The module is read while Mixin runs, so
   it must not use class literals or Minecraft or mod types.
5. If the mod can deadlock or corrupt state on region threads without a patch, list that patch in
   `requiredForParallel`. When a listed patch is disabled, out of range or fails, the server ticks
   regions serially for the session and logs which patch is missing.
6. Add `compat/mixin/<Mod>AnchorMixin`: an empty `@Pseudo` mixin with `@CompatMixin` set from the
   constants and `@Mixin(targets = {every patched class}, remap = false)`. List it under `mixins`
   in `tessellate.compat.mixins.json`.
7. Add `new <Mod>Module()` to `CompatModules`.
8. Add the mod's releases to `compat-audit.txt` and run the audit. See
   [Adding a release to the audit](#adding-a-release-to-the-audit).
9. Test it. `CompatModuleContractTest` checks every module without further code: the anchor is in
   the config, lists every patch target and matches the module's mod and range, ids and ranges are
   well formed, and the plugin's code path loads no Minecraft, mod or mixin class. For tests of the
   patches themselves, copy `ExampleModuleTest`, which builds stand-in classes with `PatchTestKit`.
   In the copy, remove `@Disabled` from `theModuleIsShipped` and delete `theTemplateIsNotShipped`.
   `theModuleIsShipped` fails if steps 6 and 7 were both missed, since then the contract test does
   not see the module.

## Adding a release to the audit

1. Add a line to `common/src/test/resources/compat-audit.txt` with the loader, Modrinth project,
   Modrinth version id and version. The version ids for a project are listed at
   `https://api.modrinth.com/v2/project/<project>/version`.
2. Run `./gradlew compatAudit`.
3. If every patch applies and the release is newer than the top of the range, widen the range. It
   is the mod's `VERSIONS` constant, such as `SablePatches.VERSIONS`, which the module, patches and
   anchor mixin share. For a plain compat mixin, it is `@CompatMixin(versions = ...)`.
4. If a patch fails, the audit prints what it expected and what it found. Update the patch. If the
   release cannot be patched, add `expect-fail=<patch id>` to its line with a comment giving the
   reason. A mixin is listed by its id, `<mod>.<class name>`.

## Adding a patch

1. If the fix calls a Minecraft method or a hook, add a symbol for it to the mod's symbol class: one
   static method that makes one call.
2. Add the hook, if there is one, as a public static method in `<Mod>Hooks`. Off region threads it
   should make the original call.
3. Add a `ClassPatch` to the mod's patch list, with the narrowest `Expect` that still survives
   refactors.
4. List the target class in the mod's anchor mixin. `CompatModuleContractTest` fails if it is
   missing.
5. Run `./gradlew test compatAudit`.

### Operations

- `PatchOp.synchronize(query, expect)` makes methods `synchronized`.
- `PatchOp.synchronizeBetween(query, before, after, expect)` makes an instance method
  `synchronized` and calls a hook on each side of the lock. The body moves to a private
  synchronized `tessellate$<name>`, and a method with the original name calls `before(this)`, the
  body, then `after(this)`, also when the body throws. Use it when something has to happen before
  the lock is taken, such as telling other threads not to wait for it. Both hooks take `Object` and
  return `void`.
- `PatchOp.guard(query, hook, expect)` makes a `void` method return at once when the hook returns
  true. The hook takes the receiver, for an instance method, and the arguments, each as its own type
  or as `Object` for a reference type. Use it to run a call somewhere else, such as on the main
  thread, without naming the mod's types.
- `PatchOp.redirectCalls` replaces calls to a Minecraft or JDK method with calls to a hook. The
  hook's parameters are the original receiver followed by the original arguments, and it has the
  same return type. The receiver can be a supertype, such as `Level` for a call on `ServerLevel`,
  if Mixin's class hierarchy confirms it. If it cannot, the patch fails.
- `PatchOp.redirectModCalls` does the same for the target mod's own methods, which a symbol class
  cannot call. Pass a `CallKind`: `VIRTUAL` (the default), `INTERFACE` or `STATIC`. The method's
  descriptor is taken from the hook's, without the receiver for an instance call, so the mod's own
  types can only appear as the receiver, declared as `Object` or a Minecraft or JDK supertype.
- `PatchOp.redirectConstructions` replaces `new T(...)` with a call to a static factory that takes
  the constructor's arguments, such as swapping a `HashMap` that region threads share for a
  concurrent map. The factory returns `T` or a subtype. It can return a supertype, such as `Map`
  for a `HashMap`, only where the next instruction uses the object as that type: a field store, a
  `return`, a call's last argument, a `throw` or a cast. Not a local variable. `T` is matched by
  the name written in the bytecode, so it must be a JDK class or one of the mod's own, never a
  Minecraft class. Branches in the arguments, such as `new ArrayList<>(b ? 1 : 2)`, work. The
  patch fails on a construction it cannot rewrite safely: no `dup`, more than one possible
  constructor call, the new object stored in a local, or a stack map frame naming it outside its
  arguments. Pass several types when releases build the same field from different classes; the
  `Expect` counts them together.
- `PatchOp.custom` runs any other edit on the `ClassNode`.

### Mixin or ClassPatch?

Plain mixins also work. Put them in `tessellate.compat.mixins.json`, mark them `@CompatMixin`, set
`require = 0`, and set `remap = false` on the class with `remap = true` on any `@At` that targets a
Minecraft member. A mixin on a Minecraft class keeps `remap` on and is not `@Pseudo`; mark the
members the other mod adds to it `@Shadow(remap = false)`. Each one is in the ledger as
`<mod>.<class name>`.

The plugin checks that every injector injected into at least one of the mixin's targets, and
records the mixin as failed when one did not. An injector that misses only some of several targets
is not caught, so give each target its own mixin where that matters. The config is not `required`,
so a mixin that cannot apply, such as one whose `@Shadow` field is missing in a release, is dropped
with a warning and recorded as failed.

Add every release in the mixin's range to `compat-audit.txt` so the audit checks it. See
[The audit](#the-audit) for what it checks. A `@Shadow` of a field that the other mod adds to a
Minecraft class makes the annotation processor warn that it cannot find the target. Mark that
field `@SuppressWarnings("target")`, since the audit checks it instead.

A mixin suits a self-contained injection at a stable point. A `ClassPatch` can also change modifiers,
match methods by shape across versions, and reach call sites that move between releases.

## Running and debugging

- `/tessellate compat` lists every patch, its status and the installed mod version.
- Once the server has started, the log has one `compat patches:` line per patched mod, and an error
  with the patch id and the reason for each patch that failed.
- Failure reports include a `Compat patches:` line.
- `-Dtessellate.patches.disable=<ids>` turns patches off. It takes a comma-separated list of patch
  ids, `<mod>.*` or `*`, and covers runtime hooks too. Disabling an anchor mixin, such as
  `sable.SableAnchorMixin`, disables every patch it anchors.
- `-Dtessellate.patches.dump=true` writes each patched class to `tessellate-patch-dump/`, to read
  with `javap -c -p`.

## Sable

Sable adds moving block structures (sub-levels) with physics. Before these patches it forced serial
ticking under Tessellate. The upstream fix,
[ryanhcode/sable#1514](https://github.com/ryanhcode/sable/pull/1514), has not been merged, and Sable
does not take outside pull requests. Sable's license, PolyForm Shield 1.0.0, rules out shipping a
modified copy. A runtime patch ships no Sable code: it changes the classes in memory, as a mixin does.

The patches cover Sable 1.0.4 to 2.0.6 on Fabric and NeoForge.

### Problems found

Reading Sable's code for every release from 1.0.4 to 2.0.6 found these problems on region threads:

| Problem | Where | Effect |
| --- | --- | --- |
| Missing chunks are loaded | `LevelAccelerator.grabChunkFast` calls `Level.getChunk(x, z)` | Needs the main thread, which is waiting for the worker: `unloaded_chunk` fallback |
| Neighbour reads load chunks | `RapierPhysicsPipeline.handleBlockChange` calls `ServerLevel.getBlockState` | Same |
| One-chunk cache without a lock | `LevelAccelerator.getChunk(int, int)`, `clearCache()` | A thread can read another thread's half-written cache entry and get the wrong chunk |
| Block changes reach the physics engine from any thread | `SubLevelPhysicsSystem.handleBlockChange` | Concurrent calls into Rapier, the native physics library |
| Two global memo maps without a lock | `VoxelNeighborhoodState.isSolid`, `isFullBlock` | Concurrent inserts corrupt the map and crash the server |

The last one is not covered by the upstream pull request or by the separate compat mod. On a test
server with Sable 2.0.6, Tessellate 1.3.0 crashed with `ArrayIndexOutOfBoundsException` in
`Reference2BooleanOpenHashMap.rehash` when two regions changed blocks in the same tick.

Two problems were on Tessellate's side:

- Sable's `PlotChunkHolder` completes only the full-chunk future, not the per-status ones, so
  `ChunkHolder.getChunkIfPresent(status)` reported a loaded plot chunk as missing. Tessellate's
  worker lookup now falls back to the full-chunk future.
- Tessellate read chunk holders from `ChunkMap` directly, which skips Sable's hook on
  `ServerChunkCache.getVisibleChunkIfPresent`. Worker reads now go through that method, and the
  `WorkerChunkResolver` API lets Tessellate ask Sable's `SubLevelContainer` for plot chunks.

### Options considered

| Option | Outcome |
| --- | --- |
| Fork Sable or ship a patched jar | Ships Sable code, which the license does not allow, and needs a new build for every release. |
| A separate compat mod with plain mixins ([sable_tessellate_compat](https://github.com/noshricardo/sable_tessellate_compat)) | Works on NeoForge with 2.0.6. Its mixins set `remap = false` while targeting Minecraft methods, so they do not apply in a Fabric install, and players have to install and update a second mod. |
| Loader coremods | Two loader-specific implementations, and Fabric has no supported equivalent. |
| A mixin config plugin running ASM patches (chosen) | One implementation for both loaders, inside Tessellate, active only when Sable is installed. |

### Patches

| Patch id | Change |
| --- | --- |
| `sable.level-accelerator.worker-chunk-reads` | Calls to `Level.getChunk(int, int)` in `LevelAccelerator` go to `SableHooks.getChunk`. On a worker, a chunk that is not loaded reads as empty instead of being loaded. |
| `sable.level-accelerator.synchronized-cache` | `getChunk(int, int)` and `clearCache()` become `synchronized`. |
| `sable.physics-system.serialize-block-changes` | `SubLevelPhysicsSystem.handleBlockChange` becomes `synchronized`. `tick` and `tickPipelinePhysics` run under the same lock, between `SableHooks.enterPhysicsStep` and `exitPhysicsStep`. See [The physics tick](#the-physics-tick). |
| `sable.common-events.batch-physics-updates` | In `SableCommonEvents.handleBlockChange`, the call to the physics system goes to `SableHooks.physicsBlockChange`. A worker queues its block changes and applies them in batches of up to 128 under one lock, and the rest when its region task ends. The main thread applies its changes at once, ahead of the batches. See [Performance](#performance). |
| `sable.rapier-pipeline.worker-neighbor-reads` | `ServerLevel.getBlockState` in `RapierPhysicsPipeline.handleBlockChange` goes to `SableHooks.getBlockState`. |
| `sable.rapier-pipeline.serialize-scene-chunks` | `RapierPhysicsPipeline.handleBlockChange`, `handleChunkSectionAddition` and `handleChunkSectionRemoval` become `synchronized`, so chunk sections added to or removed from the physics scene by the main thread do not overlap a worker's block change. |
| `sable.rapier-pipeline.main-thread-contraptions` | `RapierPhysicsPipeline.add` and `remove` for a `KinematicContraption` (a Create contraption joining the scene from its entity tick) queue the call for the main thread when called on a worker, keeping their order. |
| `sable.rapier-pipeline.worker-body-changes` | `RapierPhysicsPipeline.applyImpulse`, `applyLinearAndAngularImpulse`, `addLinearAndAngularVelocity`, `teleport` and `wakeUp` called on a worker copy their vectors and go into the worker's batch for the pipeline. |
| `sable.voxel-neighborhood.synchronized-memo` | `VoxelNeighborhoodState.isSolid` and `isFullBlock` become `synchronized`. In every release these are the only way to reach the two maps. |
| `sable.voxel-memo.solid-without-level`, `sable.voxel-memo.full-block-without-level` | The memo functions behind those two (`VoxelNeighborhoodState$1` and `$2`) get a block state's collision shape from `EmptyBlockGetter` instead of the level. They always ask at (0, 0, 0) and keep one answer per state, so the level only added a chunk load at the origin, made while holding the memo's lock. |
| `sable.physics-tickets.concurrent-map` | The map of physics chunk tickets in `PhysicsChunkTicketManager` becomes a `ConcurrentHashMap`. Plots loading on the main thread add tickets outside the physics system's lock. |
| `sable.sub-level-container.snapshot-reads` | `SubLevelContainer`'s sub-level and observer lists become `CopyOnWriteArrayList`s, `queryIntersecting` filters a snapshot instead of reading by index, and the UUID index becomes a concurrent map that treats a null UUID as absent. The main thread adding or removing a sub-level no longer breaks a worker's lookup. |
| `sable.plot-chunks.worker-resolver` | A runtime hook, not a bytecode patch: a `WorkerChunkResolver` that asks Sable's `SubLevelContainer` for plot chunks. |

The read hooks make the original call on the main thread when no region task is running, so Sable
behaves as written on clients, when parallel ticking is off, and between region tasks. On a worker,
or on the main thread while a region task is running, an unloaded chunk reads as empty, which is how
Sable already treats empty plot positions. The main thread must not load a chunk then: the hooks run
under locks that workers also take, and a load can wait for a region whose worker is waiting for
that lock. The accelerator caches the empty chunk until it reads a different chunk or the next
physics step clears its cache.

The audit covers 28 Sable releases, both loaders, from 1.0.4 to 2.0.6. Every patch applies except
`sable.rapier-pipeline.worker-neighbor-reads` on Fabric 2.0.0 and 2.0.1. Those two releases shipped
the `sable_rapier` library with Mojang names instead of intermediary names, so
`RapierPhysicsPipeline` cannot link in a Fabric install of them. The patch skips them, and they are
listed as `expect-fail` in `compat-audit.txt`.

### The physics tick

`SubLevelPhysicsSystem.tick` updates the physics chunk tickets, ticks block entities on
sub-levels, then steps the physics scene. Each part can wait for a running region: the ticket
update loads chunks, block entities change blocks in the world, and collision callbacks during the
step break blocks (a sub-level landing on ice, a drill) and move entities.

If a worker tried to apply its batch at the end of its task during the tick, it would wait for the
physics system's lock, which the tick holds, while the tick waited for that worker's region. To
avoid that, the whole tick runs between `enterPhysicsStep` and `exitPhysicsStep`. In between,
workers do not wait for the lock. They hand their queued changes to the main thread and finish
their task, and `exitPhysicsStep` applies the changes under the lock, in order, before any later
change from the same worker. The same hand-off happens whenever the main thread waits for regions
while applying a block change of its own.

Holding the lock for the whole tick also protects the chunk tickets. Sable checks whether a
section has a ticket and then adds it to the physics scene; with the lock held, a ticket update and
a worker's block change cannot both find the section untracked. The step inside the tick takes the
lock again. On entry it applies the changes handed over so far, so the step simulates changes made
earlier in the tick.

Rapier holds its own native lock for the whole step, including while a collision callback waits for
a region (for example, when a sub-level lands on TNT and the TNT is primed in another region). A
worker pushing a sub-level at that moment, through an explosion, an arrow, a dispenser or a Create
ejector, would wait for that lock in native code, where the hand-off cannot reach it. So those calls
also go into the worker's batch, on the pipeline's lock, and reach the physics engine after the
tick.

If a handed-over change throws, it is reported as a failure of the worker's region and the server
switches to serial ticking, as it would have if the worker had applied it. The exception is not
thrown into the step, where Sable would turn it into a crash.

A block change made by a collision callback during the step is applied after the step. Applying it
inside the step entered Rapier again while it was building colliders, and could hang the server.

### Performance

Sable sends every block change in a level to its physics system, which computes the shape of the
block and its six neighbours and updates the physics scene. Only one thread can do that at a time,
so a patch serializes it. Taking the lock once per block change was slow: region workers took it
thousands of times a tick and spent most of the time waiting for each other.

`tools/bench_sable.py` measures this. It builds four distant regions, each with a grid of observer
clocks that change blocks every few ticks and four Sable sub-levels resting on the grid. Each
region's TPS is read from the age of an item. `tools/ab_sable.sh <patch>` runs it in ABBA order with
the patch disabled in half the arms, on a fresh world each time. `PROFILE=1` records lock contention
with JFR, and `THROTTLING=off` turns off adaptive throttling to measure throughput without it.

Results with Sable 2.0.6 on NeoForge, async region loops and 14 workers on a 16-thread desktop. The
"batching off" column was measured before the batching patch became required; with it disabled now,
the server ticks regions serially.

| Load per region | Batching off | Batching on | Without Sable |
| --- | --- | --- | --- |
| 64×64 clocks, default config | 0.55, 0.78 TPS | 18.97, 19.06 TPS | |
| 96×96 clocks, throttling off | 3.62 TPS | 9.75 TPS | 19.58 TPS |

With batching off, workers waited about 180 ms per region tick for the physics system at the 64×64
load. Adaptive throttling then slowed those regions to as little as 1/16 rate, which is why they
dropped below 1 TPS. With batching on, the wait was about 11 ms per region tick. Batch sizes of 32,
128 and 512 gave 8.6, 9.8 and 8.2 TPS at the 96×96 load.

Batching moved some waiting onto the main thread. Block changes made on the main thread, such as
players' and some redstone ticks Tessellate runs there, had to wait for a worker's whole batch: about
1.3 s of waiting per 20 s at the 64×64 load, with single waits up to 50 ms. So the main thread now
goes ahead of the batches. A worker releases the lock after its current change and waits until the
main thread's change is done. Two ABBA rounds, on mains power:

| Per 20 s at 64×64 | Main thread waits for batches | Main thread goes ahead |
| --- | --- | --- |
| Main-thread lock waiting | 1264, 1458 ms | 349, 433 ms |
| 90th-percentile wait | 1.83, 1.98 ms | 0.03, 0.03 ms |
| Longest wait | 49.6, 19.2 ms | 1.3, 6.4 ms |
| Region TPS | 19.32, 19.37 | 19.20, 19.83 |
| Main-thread MSPT (median) | 17.5 ms | 16.0 ms |

An earlier version tracked which lock each thread was waiting for in a shared map. Every worker took
that map's lock after every change, which seemed to cost about half a TPS. A single counter of
threads going ahead had no measurable cost. Run these benchmarks on mains power; on battery the
laptop ran slower and one round of results was unusable.

The other locks, on the accelerator's chunk cache and the voxel memo maps, never showed more than
1 ms of contention in these recordings, so they stay plain `synchronized` methods. At the 96×96 load
the remaining cost is Sable's own work per block change, which runs one change at a time for the
whole level. Sable does this work even for sections its physics scene does not track and then
discards it. Skipping those would depend on Sable's internals rather than fix thread safety, so it
is not patched.

### Limits

- The patches cover the code paths that were seen to fail on region threads. Other Sable code that
  runs on a worker may need patches too; a failure report will name it.
- Sable still handles block changes one at a time per level. Batching removes the cost of passing
  the lock between regions, not the work itself.
- A worker's block changes reach Sable's physics in batches of 128 or at the end of its region
  task. The physics step reads the world as it is at that point, so no change is lost. The main
  thread applies its own changes at once, waiting only for the change a worker is applying at that
  moment. Changes made during the physics tick, by the tick itself or by a worker, are applied when
  it ends.
- `sable.common-events.batch-physics-updates`, `sable.physics-system.serialize-block-changes` and
  `sable.rapier-pipeline.worker-body-changes` are listed in `requiredForParallel`. Without any of
  them, a worker can wait for the physics tick while the tick waits for that worker's region. If
  one is disabled, out of range or fails, the server ticks regions serially for the session and
  logs why.
- A worker that reads a sub-level's velocity through Sable's API during the physics step waits for
  Rapier's lock in native code. Sable itself reads velocities only on the main thread, but a mod
  that reads them from an entity or block entity tick on a region thread could hang the server.
- A Create contraption that joins or leaves a Sable scene from a worker does so on the main thread
  after the regions finish, up to a tick later. This happens once per contraption, when it is
  assembled or removed. Doing it on the worker would hold the pipeline's lock while Create builds
  the contraption's collider.
- An explosion on a worker that reaches blocks another region owns breaks the blocks in its own
  region at once and the others on the main thread after the regions finish. Sable makes this more
  likely, since it adds the blocks of any sub-level the explosion touches. Damage and knockback
  stay on the worker, in the tick of the explosion. `Explosion.finalizeExplosion` runs once for
  each part, so a mod that hooks it sees two calls for such an explosion.
- Sable still loads neighbouring chunks on the main thread when a block changes there while no
  region task is running, as it always has. Two of Tessellate's GameTests assume that a chunk next
  to one they edit stays unloaded, so they fail when Sable is installed on the test server.
- The plot-chunk resolver calls Sable's `SubLevelContainer` from workers without a lock. This is
  safe with Sable's current code: the plot array has a fixed size and a plot's chunk holders are
  final fields, so a worker sees either no plot or a complete one. A Sable release that changes
  this needs the resolver checked again.
- A new Sable release needs an audit run before the patches apply to it. The version range keeps the
  patches off unaudited releases.

## Other mods

Plain [compat mixins](#mixin-or-classpatch), not `ClassPatch`es: each is a self-contained injection
and none is in a `CompatModule`. Ids are `<mod>.<class name>`. Their `@At` targets name no Minecraft
members; Minecraft types in handlers and `@Shadow`s are remapped with the jar. `compatAudit` checks
each one against every release in its range, for every loader the mod ships for: 131 releases in
all. In-game testing has been on NeoForge, and not of every release.

| Mod | Release | Mixins | Change |
| --- | --- | --- | --- |
| Jade | 15.6.0 to 15.11.1 | `BlockAccessorImplMixin`, `EntityAccessorImplMixin` | Server data providers run on the main thread without a lease. The target block's chunk (`TessellateApi.leaseRegion`) or the entity (with its neighbouring cells) is leased before the provider lookup. |
| Lithostitched | 1.6.8 to 1.8.1 | `VillagerTypeMixin` | `VillagerType.TYPE_TO_TAG_CACHE` becomes a `ConcurrentHashMap`; villager lookups on workers fill it. |
| Simple Voice Chat | 2.6.0 to 2.6.28 | `ServerProcessThreadMixin`, `ServerKeepAliveMixin`, `AudioSenderImplMixin` | The voice thread's connect and disconnect events, plugin callbacks and reconnect run through `MinecraftServer.execute`, in order. A connect or reconnect for a player who has left by then is dropped; disconnects always run. A player still online is leased first. The plugin API's `AUDIO_SENDERS` becomes a `ConcurrentHashMap`. |
| Hunger Strike | 9.0.0 | `ExtendedPlayerMixin` | The static `startHungerMap`, written by every player tick, becomes a `ConcurrentHashMap`. Server player ticks run on the main thread, so this is defensive there; in singleplayer the client thread writes the same map. |

Jade and Simple Voice Chat inject into javac-named lambdas, so a release that renames them is
recorded as failed. Simple Voice Chat's keepalive lambda is `$3` up to 2.6.26 and `$5` from 2.6.27;
the mixin names both. Simple Voice Chat reports its version as `1.21.1-2.6.24`, so its mixins set
`versionPrefix = "1.21.1-"`.

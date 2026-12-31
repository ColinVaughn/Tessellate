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

It models only the features the compat mixins use: `@Inject`, `@WrapOperation` and `@WrapMethod`; `@At` `HEAD`,
`TAIL`, `RETURN`, `INVOKE` and, for reads of static fields, `FIELD`; `@Local`, `@Coerce`, `@Shadow`, `@Final` and `@Mutable`. A mixin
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
- `PatchOp.answer(query, hook, expect)` is the same for a method that returns an object. The hook
  returns `Object[]`: null to let the method run, or an array with the value to return instead.
- `PatchOp.redirectCalls` replaces calls to a Minecraft or JDK method with calls to a hook. The
  hook's parameters are the original receiver followed by the original arguments, and it has the
  same return type. The receiver can be a supertype, such as `Level` for a call on `ServerLevel`,
  if Mixin's class hierarchy confirms it. If it cannot, the patch fails.
  The call is edited in place, through a synthetic `tessellate$redirect$<hook>` bridge when the
  receiver is widened, so another mod's `@WrapOperation` on the same call still applies, around
  the hook. A call to an instance method of the patched class goes through a bridge that is one too:
  it can be to the handler of another mod's `@Redirect`, and MixinExtras crashes the game if such a
  call turns static under a `@WrapOperation`.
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

The patches cover Sable 1.0.4 to 2.0.7 on Fabric and NeoForge.

### Problems found

Reading Sable's code for every release from 1.0.4 to 2.0.7 found these problems on region threads:

| Problem | Where | Effect |
| --- | --- | --- |
| Missing chunks are loaded | `LevelAccelerator.grabChunkFast` calls `Level.getChunk(x, z)` | Needs the main thread, which may wait for a lock that the worker holds: `unloaded_chunk` fallback |
| Neighbour reads load chunks | `RapierPhysicsPipeline.handleBlockChange` calls `ServerLevel.getBlockState` | Same |
| One-chunk cache without a lock | `LevelAccelerator.getChunk(int, int)`, `clearCache()` | A thread can read another thread's half-written cache entry and get the wrong chunk |
| Block changes reach the physics engine from any thread | `SubLevelPhysicsSystem.handleBlockChange` | Concurrent calls into Rapier, the native physics library |
| The physics library has no lock before Sable 2.0 | `Rapier3D`, whose native state is one `static mut` for all levels | Two threads in it at once corrupt its memory, and the server process dies without a Java error |
| Two global memo maps without a lock | `VoxelNeighborhoodState.isSolid`, `isFullBlock` | Concurrent inserts corrupt the map and crash the server |
| Sub-levels tick and move apart from the region they are in | `SubLevelContainer.tick`, `SubLevelAssemblyHelper.moveBlocks` | The main thread and a region, or two regions, change the same blocks and entities |
| One pose array per physics pipeline | `RapierPhysicsPipeline` (`cache`, `poseCache` since 2.0) | A region gets the pose or velocity another region just read |
| Entities move along with a sub-level once per tick of their own | `SubLevelEntityCollision.collide` | In a slow region they slip off a moving sub-level |
| One set of scratch vectors per level | `Level.sable$getJOMLSink` | Entities on workers are placed with each other's coordinates |
| Mass and lift sums through shared state | `MassTracker`, `FloatingBlockData` | Wrong mass or lift, or a corrupt memo map |
| Collisions check every block an entity's sub-level jumped across | `SubLevelEntityCollision.collide` | The server stands still for minutes, also without Tessellate |

The memo maps are not covered by the upstream pull request or by the separate compat mod. On a test
server with Sable 2.0.6, Tessellate 1.3.0 crashed with `ArrayIndexOutOfBoundsException` in
`Reference2BooleanOpenHashMap.rehash` when two regions changed blocks in the same tick.

Some problems were on Tessellate's side:

- Sable's `PlotChunkHolder` completes only the full-chunk future, not the per-status ones, so
  `ChunkHolder.getChunkIfPresent(status)` reported a loaded plot chunk as missing. Tessellate's
  worker lookup now falls back to the full-chunk future.
- Tessellate read chunk holders from `ChunkMap` directly, which skips Sable's hook on
  `ServerChunkCache.getVisibleChunkIfPresent`. Worker reads now go through that method, and the
  `WorkerChunkResolver` API lets Tessellate ask Sable's `SubLevelContainer` for plot chunks.
- On NeoForge, `Entity.setPosRaw` loads the chunk an entity moves into. A worker now leaves that
  load to the main thread. A sub-level that carries an item or experience orb out of the loaded area
  gets there most easily, but nothing about it is specific to Sable.
- NeoForge records the blocks an item places in fields of the level, which all regions share. Each
  worker now has its own.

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
| `sable.rapier-pipeline.skip-unseen-changes` | `RapierPhysicsPipeline.handleBlockChange` returns at once if the old and the new state are of the same block and give the physics engine the same shape, friction, buoyancy, restitution and collision callback, as most redstone does. The physics system still updates mass and wakes bodies. Applies to serial ticking as well. |
| `sable.rapier-pipeline.serialize-scene-chunks` | `RapierPhysicsPipeline.handleBlockChange`, `handleChunkSectionAddition` and `handleChunkSectionRemoval` become `synchronized`, so chunk sections added to or removed from the physics scene by the main thread do not overlap a worker's block change. |
| `sable.rapier-pipeline.main-thread-contraptions` | `RapierPhysicsPipeline.add` and `remove` for a `KinematicContraption` (a Create contraption joining the scene from its entity tick) queue the call for the main thread when called on a worker, keeping their order. |
| `sable.rapier-pipeline.worker-body-changes` | `RapierPhysicsPipeline.applyImpulse`, `applyLinearAndAngularImpulse`, `addLinearAndAngularVelocity`, `teleport` and `wakeUp` called on a worker copy their vectors and go into the worker's batch for the pipeline. |
| `sable.rapier-pipeline.worker-velocities` | `RapierPhysicsPipeline.getLinearVelocity` and `getAngularVelocity` called on a worker return the velocity the main thread recorded after the last physics tick. |
| `sable.sub-level-container.record-velocities` | When `ServerSubLevelContainer.tick` returns, the main thread records the velocities of the level's sub-levels. |
| `sable.rapier-pipeline.lease-for-handles` | When `RapierPhysicsPipeline.addConstraint`, `addRope` or `addBox` is called, the scene is marked. From then on, `lease-regions` waits for all regions of the level. A worker that adds one while a physics tick runs first waits for the end of that tick. |
| `sable.rapier-natives.serialize-calls` | Every native method of `Rapier3D` except `step` becomes `synchronized`. |
| `sable.physics-system.worker-objects` | `SubLevelPhysicsSystem.addObject` and `removeObject`, for ropes, boxes and similar objects, run under the system's lock when a worker calls them, and the set of objects is a concurrent one. |
| `sable.voxel-neighborhood.synchronized-memo` | `VoxelNeighborhoodState.isSolid` and `isFullBlock` become `synchronized`. In every release these are the only way to reach the two maps. |
| `sable.voxel-memo.solid-without-level`, `sable.voxel-memo.full-block-without-level` | The memo functions behind those two (`VoxelNeighborhoodState$1` and `$2`) get a block state's collision shape from `EmptyBlockGetter` instead of the level. They always ask at (0, 0, 0) and keep one answer per state, so the level only added a chunk load at the origin, made while holding the memo's lock. |
| `sable.physics-tickets.concurrent-map` | The map of physics chunk tickets in `PhysicsChunkTicketManager` becomes a `ConcurrentHashMap`. Plots loading on the main thread add tickets outside the physics system's lock. |
| `sable.sub-level-container.snapshot-reads` | `SubLevelContainer`'s sub-level and observer lists become `CopyOnWriteArrayList`s, `queryIntersecting` filters a snapshot instead of reading by index, and the UUID index becomes a concurrent map that treats a null UUID as absent. The main thread adding or removing a sub-level no longer breaks a worker's lookup. |
| `sable.sub-level-container.lease-regions` | `ServerSubLevelContainer.tick` runs between `SableHooks.leaseLinkedRegions` and `updateLinks`. See [Regions and sub-levels](#regions-and-sub-levels). |
| `sable.assembly-helper.lease-regions` | `SubLevelAssemblyHelper.moveBlocks` first waits for the regions that own the chunks the blocks come from and go to. |
| `sable.level-plot.main-thread-chunks` | `LevelPlot.expandIfNecessary` called on a worker leaves adding the plot chunk to the main thread. |
| `sable.sub-level.split-of-removed` | If a sub-level loses its last block while `ServerSubLevel.tick` splits it, Sable 2.0 and later throw and the server stops, with or without parallel ticking. The exception is dropped: nothing is left to split. |
| `sable.serializer.save-of-removed` | A save between a sub-level losing its last block and the next tick makes Sable 2.0 and later throw, with or without parallel ticking, and an autosave then stops the server. `SubLevelSerializer.serialize` takes the velocity of a sub-level whose body is gone as zero. |
| `sable.physics-system.skip-removed-sub-levels` | `SubLevelPhysicsSystem.updateMassDataFromBlockChange` skips a sub-level that lost its last block while the change waited in a worker's batch. |
| `sable.rapier-pipeline.worker-pose-buffer` | Each read of `RapierPhysicsPipeline`'s `double[]` field goes through `SableHooks.poseBuffer`, which gives each worker its own array. |
| `sable.mass-tracker.synchronized-inertia` | `MassTracker.addBlockInertia` becomes `synchronized`. All sub-levels share the matrix it works in. |
| `sable.mass-tracker.center-of-mass-memo` | The center of mass memo becomes `synchronized` and gets collision shapes from `EmptyBlockGetter`. |
| `sable.floating-blocks.worker-scratch` | `FloatingBlockData.addData` uses a matrix and a vector per worker. Sable has one of each for all floating blocks. |
| `sable.entity-collision.limit-to-blocks` | `SubLevelEntityCollision.collide` checks only the part of a box of more than 1024 blocks where the sub-level has blocks. Applies to serial ticking as well. |
| `sable.LevelReusedVectorsMixin` | A compat mixin: `Level.sable$getJOMLSink` returns a worker's own vectors. |
| `sable.sub-levels.region-links` | A runtime hook: reports where each sub-level is to `RegionLinks`. |
| `sable.sub-levels.carry-late-entities` | A runtime hook: keeps how each sub-level moved in the last 128 ticks. Sable moves an entity along by the latest movement when the entity ticks. In a slow region an entity can miss a tick, or tick twice in one. Before its tick it is moved by the movements it missed, or back by the one it is about to get again. Mobs that Sable did not move along in their last tick, such as fish in water, are left alone, and so are teleported ones that no longer stand on the sub-level. |
| `sable.plot-chunks.worker-resolver` | A runtime hook, not a bytecode patch: a `WorkerChunkResolver` that asks Sable's `SubLevelContainer` for plot chunks. If a sub-level jumps away from an entity standing on it, Sable looks for the entity beyond all plots; the chunks there read as empty. |

The read hooks make the original call on the main thread when no region task is running, so Sable
behaves as written on clients, when parallel ticking is off, and between region tasks. On a worker,
or on the main thread while a region task is running, an unloaded chunk reads as empty, which is how
Sable already treats empty plot positions. The main thread must not load a chunk then: the hooks run
under locks that workers also take, and a load can wait for a region whose worker is waiting for
that lock. The accelerator caches the empty chunk until it reads a different chunk or the next
physics step clears its cache.

The audit covers 30 Sable releases, both loaders, from 1.0.4 to 2.0.7. Every patch applies except
`sable.rapier-pipeline.worker-neighbor-reads` and `skip-unseen-changes` on Fabric 2.0.0 and 2.0.1. Those two releases shipped
the `sable_rapier` library with Mojang names instead of intermediary names, so
`RapierPhysicsPipeline` cannot link in a Fabric install of them. The patches skip them, and they are
listed as `expect-fail` in `compat-audit.txt`.

### Regions and sub-levels

The blocks of a sub-level are in a plot, millions of blocks from where the sub-level appears. The
plot and the place it appears in would tick as two regions, yet entities near a sub-level collide
with it, stand on it and change its blocks, and its block entities change the world around it.

So each sub-level is a `RegionLink` between the cells of its plot and the cells under its bounding
box. The regions near a link, and near links that can touch each other, are merged into one. When a
sub-level moves away or is removed, the region splits again.

Sable moves, splits, loads and removes sub-levels on the main thread, at the start of the level
tick. `lease-regions` makes the main thread wait for the linked regions first, and applies the new
links right after, before anything in the level ticks. Regions without a sub-level keep running
throughout.

A worker sees only the sub-levels linked to its region: `snapshotFilter` leaves out the others,
which the main thread may be moving. Sub-levels that appear later in the tick, such as one just
assembled, are linked in the next tick, and entities do not collide with them until then.

Two more fixes for Sable are ordinary mixins on Minecraft classes. `TamableAnimalMixin` lets one pet
at a time check a teleport target, since Sable's check uses one box for all pets. On Fabric,
`SableIgnoreOnPlaceMixin` keeps Sable's flag for assembling sub-levels from muting `onPlace` of
blocks that regions place meanwhile.

A server with one large cluster of sub-levels therefore ticks that cluster as one region.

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

Before Sable 2.0 the library has no lock at all, and all levels share its state, so locks per level or
per pipeline are not enough. Since 2.0 each scene has two locks, and the library takes them in one
order for impulses, motors and joints and in the other for new sub-levels, boxes and ropes, so two
threads can block each other for good. So every native method except the step takes one lock. The step does
not, since its callbacks can wait for a region; workers are kept out during it by the hand-off above. A
worker can still call the library while another level steps. That is safe: a step changes only its own
level's scene, and what all levels share is only changed by calls that are handed off.

Constraints, ropes and boxes give a mod's block entity a handle, such as that of a Create sticker,
that it calls the library with directly, past the hand-off. So once a level's scene has had one, its
physics tick waits for all regions of that level. Until then, only for those with a sub-level. A worker
that creates the first one while the tick runs waits for its end. Its region counts as idle to the main
thread meanwhile (`RegionPause`), so a collision callback that needs the region does not wait for the
worker in turn.

A worker never asks Rapier for a velocity. The main thread records the velocities of all sub-levels
after each physics tick, and workers read those, plus all velocity changes made since, whether they
have reached the engine or are still in a batch. A worker's impulses count from the next physics tick.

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
load. Adaptive throttling then slowed those regions to as little as 1/16 of full speed, which is why they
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
the remaining cost is Sable's own work per block change. `sable.rapier-pipeline.skip-unseen-changes` leaves out
the most expensive part of it for changes that physics cannot tell apart, such as redstone turning on
or off. This load has six regions of redstone clocks, 16 layers each, on servers that tick as fast as
they can, with the patch on and off in ABBA order. Each number is one server's mean region TPS:

| Setup | Patch off | Patch on |
| --- | --- | --- |
| Sable 2.0.6 | 17.7, 18.7, 19.2, 19.6 | 32.1, 33.8, 34.8, 35.9 |
| Sable 1.0.4 | 17.9, 20.0 | 35.8, 41.3 |

A real server does not tick faster than 20 TPS; there the difference is time left for other work.

`sable.entity-collision.limit-to-blocks` is about one bad tick instead. For this, six sub-levels with
two pigs on each jumped about 2000 blocks within a physics tick. The time until pigs from all six had
arrived, one run per number, with small sub-levels unless noted:

| Setup | Patch off | Patch on |
| --- | --- | --- |
| Sable 2.0.6, serial | 113.4, 115.0 s | 2.8, 3.0, 3.2, 3.2 s |
| Sable 2.0.6, serial, larger sub-levels | 104.8 s | 2.7 s |
| Sable 1.0.4, serial | 104.2, 131.3 s | 3.4 s |
| Sable 2.0.6, parallel | 13.8, 14.2 s | 2.0, 2.0, 2.9 s |

In the serial runs that is a single tick. Both Sable 1.0.4 servers with the patch off then ran out of
memory while they saved hundreds of empty chunks of the plot grid, which the search had loaded. What is
left with the patch is Minecraft moving each pig 2000 blocks and loading the chunks there. To see
whether the patch leaves out any block, a test build searched 262 large boxes for blocks outside the
sub-level's bounds and found none.

### Limits

- The patches cover the code paths that were seen to fail on region threads. Other Sable code that
  runs on a worker may need patches too; a failure report will name it.
- Sable still handles block changes one at a time per level. Changes that physics cannot tell apart
  cost little. Changes that add, remove or reshape blocks still cost Sable's full work.
- Two patches do not apply on Fabric with Sable 2.0.0 and 2.0.1. Nothing is lost by that: the
  physics library in those two releases was published with names that no Fabric server has, so Sable
  does not run there with or without Tessellate.
- A worker's block changes reach Sable's physics in batches of 128 or at the end of its region
  task. The physics step reads the world as it is at that point, so no change is lost. The main
  thread applies its own changes at once, waiting only for the change a worker is applying at that
  moment. Changes made during the physics tick, by the tick itself or by a worker, are applied when
  it ends.
- `sable.common-events.batch-physics-updates`, `sable.physics-system.serialize-block-changes`,
  `sable.rapier-pipeline.worker-body-changes`, `sable.rapier-pipeline.worker-velocities`,
  `sable.sub-level-container.record-velocities`, `sable.rapier-pipeline.lease-for-handles`,
  `sable.rapier-natives.serialize-calls`, `sable.sub-level-container.lease-regions` and
  `sable.sub-levels.region-links` are listed in `requiredForParallel`. Without one of the first
  four, a worker can wait for the physics tick while the tick waits for that worker's region.
  Without the fifth, workers would read no velocities. Without the next two, two threads can be in
  the physics library at once. Without the last two, a region and the main thread can change the
  same sub-level. If one is disabled, out of range or fails, the server ticks regions serially for the session and logs why.
- A Create contraption that joins or leaves a Sable scene from a worker does so on the main thread
  after the regions finish. That is before the next physics step, the first to use it either way,
  unless its region runs past the end of the server tick; then it is before the step after that.
  This happens once per contraption, when it is assembled or removed. Doing it on the worker would
  hold the pipeline's lock while Create builds the contraption's collider.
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
- The fall of an entity starts anew when a sub-level carries it through a chunk that is not loaded.
  Sable loads all chunks on the way to look for water or a ladder, which takes minutes after a far
  jump. So such an entity can take less fall damage than with Sable alone, never more.
- A new Sable release needs an audit run before the patches apply to it. The version range keeps the
  patches off unaudited releases.

## Create

Create 6.0.10 on NeoForge, which Sable needs as well. A server with creative motors in several
regions fell back to serial ticking in a test: every shaft, cog and motor of a level joins its
network through one plain `HashMap`. Reading the rest of Create for the same pattern gave the list
below. The code is in `compat/create`, and `CreateModule` lists the patches.

Three rules cover all of them:

- A collection that regions share becomes a concurrent one, and scratch space becomes one per thread.
- Something that spans regions and changes in several steps takes a lock. The main thread never
  waits for a region while it holds one of these locks, since that region may want the lock.
- Rail networks and packagers of other regions change on the main thread. This happens when somebody
  lays or removes rails, places a station, signal or observer, or requests items, not every tick.

| Patch id | Change |
| --- | --- |
| `create.torque-propagator.shared-networks` | Kinetic blocks in every region join and leave networks in one map per level. Two that ask for a new network at once get the same one. |
| `create.kinetic-network.shared-members` | A long shaft of which only the ends are loaded is one network in two regions. Its totals change under a lock, and each region tells its own blocks about them. A block that joins as the last one of another region leaves keeps the network. Create Aeronautics redirects two calls that this changes; both work together. |
| `create.windmill.sails-once` | The totals of a network can ask for the speed of a windmill in another region that comes apart at that moment. |
| `create.link-handler.shared-networks` | Redstone links of one frequency form a network across regions. Adding, removing and updating one takes a lock, and a link that reads a network without it sees no change half made. |
| `create.link-block-entity.late-signals` | A strength that another region sets while a redstone link tells its neighbours the last one is told next tick, and not forgotten. |
| `create.link-behaviour.alive-without-block-entity` | A link that is neither removed nor unloaded is alive. Looking its block entity up as well would make the main thread wait for the link's region while it holds the lock above. |
| `create.link-frequency.shared-cache` | Links in every region look their items up in one map of frequencies. |
| `create.potion-mixing.shared-recipes` | The first mixer that holds a potion container works out the recipes for potions, which two regions can do at once. |
| `create.cure-zombie-villager.own-apple` | Potato cannons in every region cure zombie villagers with the golden apple of one fake player. Each hit gets an apple of its own. |
| `create.belt-helper.shared-cache` | Belts in every region fill one map of which items stand upright. |
| `create.belt-shapes.shared-cache` | The shapes of belts are cached in maps that every region fills. |
| `create.chute-shapes.shared-cache` | The shapes of chutes are cached in maps that every region fills. |
| `create.packager-link.shared-cache` | Stock links in every region fill one map of where their bulb is. |
| `create.brass-tunnel.own-scratch` | A brass tunnel works out where its items go in two static collections. Each thread gets its own, or two tunnels would send each other's items. |
| `create.deployer-handler.own-drops` | The drops that a deployer catches are listed by position in a static map. Each thread gets its own. |
| `create.cobble-gen.locked-level` | Drills on cobblestone generators work out what they dig in one shared stand-in level. |
| `create.extendo-grip.own-damage-source` | The source of the damage being dealt is kept in a static field from the damage event to the knockback event. Each thread gets its own. |
| `create.enchant-power-source.thread-safe-random` | Display links in every region draw from one random source. |
| `create.registry.locked-invalidate` | Reading one of Create's registries takes a lock; so does clearing its cache. |
| `create.criterion-trigger.shared-listeners` | Machines in every region award advancements, which changes who listens for them. |
| `create.tick-cache.shared-timestamps` | Stock links, stock summaries and schematics are kept in caches that every region uses. Two regions that fill one at once get the same entry. |
| `create.logistics.shared-networks` | Stock links of one network can be in many regions, which add and remove them while the main thread goes through the networks. |
| `create.logistics-data.shared-networks` | The networks read from the save are in a map as above. |
| `create.logistics-network.shared-links` | The links of a network are in sets that every region changes. |
| `create.request-promises.locked` | Factory gauges and packagers change the promises of a network while the main thread ages them. All of it takes the queue's lock, and on the main thread what follows a change waits until the lock is free. |
| `create.inventory-summary.locked-order` | A summary sorts its stacks when they are first asked for, which two regions can do at once. |
| `create.logistics-requests.lease-packagers` | A request takes items out of packagers anywhere in the network. If their regions are not the caller's, the main thread makes it, with those regions leased. |
| `create.packager.known-items` | A region that asks a packager of another for its stock gets what that packager counted last, and the packager's own region counts again. A count that others may be reading is copied before it is changed. |
| `create.railways.shared-maps` | Regions look up trains and rail networks while the main thread changes them. |
| `create.railway-data.shared-maps` | The railways read from the save are in maps as above. |
| `create.edge-points.shared-maps` | Stations, signals and observers look themselves up in their rail network. |
| `create.signal-boundary.shared-signals` | A signal reads which signals share its place while the main thread adds and removes them. |
| `create.track-propagator.main-thread-rails` | Rail networks change on the main thread, which moves trains through them. What a removed rail was connected to is looked up at once, before the rail is gone. |
| `create.track-block.main-thread-portals` | A rail that is placed at a portal places its other end in another level, which the main thread does. A worker that takes one away does not load the other end. |
| `create.track-block-entity.main-thread-portals` | A rail at a portal that is removed breaks its other end in another level, which the main thread does. |
| `create.track-targeting.main-thread-edge-points` | Stations, signals and observers are put on and taken off their rail network on the main thread. |
| `create.global-station.shared-ports` | Postboxes join a station while a train there exchanges its mail. |
| `create.station.main-thread-schedule` | A station gives a train its schedule on the main thread, which is following it. |
| `create.train-display.locked-arrivals` | Display links read the arrivals of trains while the main thread works them out again. |
| `create.train.lease-carriages` | The main thread moves, saves and removes the carriages of a train, and waits for the regions that tick them first. |
| `create.contraption-collider.lease-contraption` | The main thread pushes entities off a contraption, and waits for the region that moves it first. |
| `create.coupling-physics.lease-carts` | The main thread moves coupled minecarts, and waits for the regions that tick them first. |

Two mixins do what a patch cannot. `create.WorldAttachedMixin` covers `WorldAttached`, a class of the
library that Create ships, in which it keeps its contraptions, minecarts, elevators, toolboxes and
pipe flows by level. Two regions that ask first get the same collection, and the ones Create puts in
are replaced by concurrent ones. `create.CriterionTriggerBaseMixin` does the same for the listeners of
Create's advancements.

Create's own 64 GameTests pass with its machines on region threads, each test in a region of its own
or all in one. Trains between stations 768 blocks apart, a stock network and a kinetic network over
several regions gave the same arrivals, orders and stress as serial ticking. Some of Create's tests
have deadlines in server ticks. They can miss them on a server that has just started, when a region is
slow and the adaptive throttle leaves out some of its ticks; with throttling and independent region
loops off they pass, except when one that waits for a random drop is unlucky, as in serial ticking.

Track curves, chain conveyors, display boards and ejectors reach further than the chunks around them
are loaded, so at the edge of the loaded area they read chunks that are not. This needs no patch: the
region waits until the main thread has loaded the chunk, as in vanilla.

What this changes for players:

- A factory gauge or stock ticker sees the stock of packagers in another region as those last counted
  it, up to a tick later than its own.
- A station, signal or observer that is placed joins its rails when its region has finished its tick.
- Blocks at the far end of a long shaft learn of a change to its stress up to a tick later, if
  another region ticks them.

## Other mods

Plain [compat mixins](#mixin-or-classpatch), not `ClassPatch`es: each is a self-contained injection
and none is in a `CompatModule`. Ids are `<mod>.<class name>`. Their `@At` targets name no Minecraft
members, except in `ChunkEventListenersMixin`, whose mod is only for NeoForge; Minecraft types in
handlers and `@Shadow`s are remapped with the jar. `compatAudit` checks
each one against every release in its range, for every loader the mod ships for: 372 releases in
all. In-game testing has been on NeoForge, and not of every release.

| Mod | Release | Mixins | Change |
| --- | --- | --- | --- |
| Jade | 15.6.0 to 15.11.1 | `BlockAccessorImplMixin`, `EntityAccessorImplMixin` | Server data providers run on the main thread without a lease. The target block's chunk (`TessellateApi.leaseRegion`) or the entity (with its neighbouring cells) is leased before the provider lookup. |
| Lithostitched | 1.6.8 to 1.8.1 | `VillagerTypeMixin` | `VillagerType.TYPE_TO_TAG_CACHE` becomes a `ConcurrentHashMap`; villager lookups on workers fill it. |
| Simple Voice Chat | 2.6.0 to 2.6.28 | `ServerProcessThreadMixin`, `ServerKeepAliveMixin`, `AudioSenderImplMixin` | The voice thread's connect and disconnect events, plugin callbacks and reconnect run through `MinecraftServer.execute`, in order. A connect or reconnect for a player who has left by then is dropped; disconnects always run. A player still online is leased first. The plugin API's `AUDIO_SENDERS` becomes a `ConcurrentHashMap`. |
| Hunger Strike | 9.0.0 | `ExtendedPlayerMixin` | The static `startHungerMap`, written by every player tick, becomes a `ConcurrentHashMap`. Server player ticks run on the main thread, so this is defensive there; in singleplayer the client thread writes the same map. |
| FastSuite | 6.0.7 | `CachedRecipeListMixin`, `AuxRecipeManagerMixin` | A region thread looks recipes up in an index instead of waiting for FastSuite's thread pool. See [FastSuite](#fastsuite). |
| Quark | 4.1-473 to 4.1-491 | `QuarkFeedingTroughMixin` | The animals that use a feeding trough, and the fake players that hold its food, are in static collections. Both become concurrent, and a fake player goes to one animal only. An animal checks its own trough instead of every animal's, and clears up after animals that were removed. |
| Lithium | 0.14.0 to 0.15.4 | `LithiumInternerMixin`, `GameEventDispatcherStorageMixin` | The set of entity trackers that all hoppers of a level share gets a lock; without one, a region could search it forever. The map of game event listeners by chunk (from 0.14.5) can be read while the main thread or another region changes it. |
| Immersive Engineering | 12.0.0 to 12.4.2 | `ConveyorHandlerMixin` | The entities that conveyors have moved in the current tick are kept per thread. All regions shared one set, and emptied it for each other. |
| | | `GlobalWireNetworkMixin`, `LocalWireNetworkMixin`, `RedstoneNetworkHandlerMixin`, `WireCollisionDataMixin`, `WireDamageHandlerMixin` | The wires of a level are one network, whichever regions they cross. A region that changes it, such as with a redstone breaker, has the main thread do that and waits. Regions can read it meanwhile. The main thread finishes a change, or moving the energy of a tick, before it does anything else that a region asks for. The network of each level is looked up by level: the mod keeps only the last one, and two levels could get each other's. |
| | | `EnergyConnectorBlockEntityMixin`, `ConnectorEnergyStorageMixin` | The main thread moves energy along the wires while machines in regions fill and empty the connectors. Every change of a connector's energy takes its lock. |
| | | `ConnectorRedstoneBlockEntityMixin`, `ConnectorProbeBlockEntityMixin`, `RedstoneTimerBlockEntityMixin`, `RadioTowerLogicMixin`, `RadioTowerStateMixin` | A redstone signal that changes while a connector or a radio tower reads the signals is read again in the next tick, and not missed. |
| | | `ElectricLanternBlockEntityMixin`, `FloodlightBlockEntityMixin` | A lamp's own use of energy and what the wires bring take a lock. |
| | | `ConnectionMixin`, `ConnectionPointMixin` | What the wire network mixins need to know of a wire: where its ends are, and whether it was removed already when a region's change of it gets to the main thread. A region does not keep the network it found for a wire, which could be changing. |
| | | `WirelessRedstoneHandlerMixin`, `WorldMapMixin`, `MetalPressPackingRecipesMixin`, `MetalPressPackingRecipeMixin`, `MetalPressRecipeMixin` | The radio towers of a level, what fluid pipes lead to, and what metal presses pack and unpack items to can be read while another region changes them. One region at a time sorts the recipes by mold. |
| Applied Energistics 2 | 19.0.20-beta to 19.2.20 | `TickHandlerMixin`, `ManagedGridNodeMixin`, `GridConnectionMixin`, `TickManagerServiceMixin` | What a region queues for the next tick goes to the main thread first, which owns the queues. So does waking a machine up or putting it to sleep. A region that places, breaks, turns or colours a block of an ME network has the main thread change the network. |
| | | `EnergyServiceMixin`, `StoredEnergyAmountMixin`, `MEChestBlockEntityMixin`, `QuartzFiberPartMixin` | Every step that goes through the energy storages of a network takes a lock, and so does every change of one storage. The main thread can hold it while it waits for a region, so a region that does not get it within 50 ms has the main thread do the step afterwards. An ME chest that gets energy changes its lights after that. Networks that share energy are connected, and a quartz fiber between them placed or removed, on the main thread. |
| Ender IO | 8.1.0 to 8.2.15-beta | `ObeliskAreaManagerMixin`, `TravelTargetSavedDataMixin` | The obelisks near a chunk, which every mob that spawns looks up, get a lock. The map of travel anchors becomes a `ConcurrentHashMap`. |
| Modonomicon | 1.111.2 to 1.124.1, NeoForge | `BookUnlockStateManagerMixin` | An advancement that a player makes in a region is noted on the main thread, which empties the sets of players to update. The Fabric releases give no version, so the mixin does not apply there. |
| Mowzie's Mobs | 1.8 to 1.8.2 | `ElokosaLeapGoalMixin`, `WanderLeapGoalMixin` | An Elokosa that looks for a place to leap to searches for its leader once, and not twice for each side of each block near it. |
| Ars Nouveau | 5.8.2 to 5.14.0 | `FamiliarEntityMixin` | The static set of familiars, which every hit and potion effect goes through, becomes concurrent. It still holds them weakly. A familiar is added again when it gets its owner, and in any tick in which it is missing, because a search in another region removes those without one. |
| Iron's Spells 'n Spellbooks | 3.10.1 to 3.16.5 | `DamageSourcesMixin`, `GuidingBoltManagerMixin`, `CameraShakeManagerMixin`, `CameraShakeIdMixin` (from 3.14.8), `PortalManagerMixin`, `SummonManagerMixin` and `ImmolateEffectMixin` (from 3.14.4) | The mod keeps the entities that ignore their next knockback, guiding bolts, camera shakes, portals, summoned creatures and immolations once for the whole server. Those collections become concurrent ones. The packet with all camera shakes gets a copy of the list, which may change while a network thread writes it. The main thread removes portals, because that removes the other end too. It also tells a summoner that a creature died, with the summoner's region leased. An immolation's duration, which was in a static field between two calls, is kept per thread. |
| Curios | 9.2.0 to 9.6.1 | `CuriosEventHandlerMixin` | What it remembers for a tick of who wears a mask against endermen can be read while an enderman in another region empties it. |
| Create Aeronautics | 1.0.2 to 1.3.3 | `BalloonMapMixin`, `BalloonMixin`, `ServerBalloonMixin` (from 1.3.0) | The balloons of a level and the burners of a balloon can be read while other regions change them. The main thread leases a balloon's region before it ticks the balloon, and removes or merges only those it has ticked. The vector that all balloons calculate their lift in is per thread. |
| | | `PropellerActorBehaviourMixin`, `BoreheadBearingBlockMixin`, `SimBlockMovementChecksMixin` | The static vectors of propellers, and the static lists of blocks that move along in an assembly, are per thread. |
| | | `LevititeCrystallizerManagerMixin`, `LaunchedPlungerServerHandlerMixin`, `LodestoneTrackingMapMixin`, `MagnetMapMixin`, `ServerLevelRopeManagerMixin` | The levitite blend, plungers, lodestones, redstone magnets and ropes of a level can be read while other regions change them. `offroad:borehead_bearing`, `simulated:docking_connector` and `simulated:redstone_magnet` tick on the main thread through the `main_thread` tag. |
| Modern Industrialization | 2.5.0 to 2.5.14 | `ChunkEventListenersMixin`, `ChunkPosMultiMapMixin` | A multiblock machine hears of its blocks that change in a region, not only on the main thread. The map of who listens to which chunk gets a lock. |
| Immersive Portals | 6.0.3 to 6.0.7 | `PacketRedirectionMixin` | Its check for packets sent off the server thread, which logged an error with a stack trace for each, accepts region threads. |

Naturalist 2.0.0 to 2.1.1 adds a set of mob parts to `Level` with a mixin of its own, and goes through it in every
entity search. Another mixin cannot shadow that field, so there is no compat mixin for it: `LevelMixin`
replaces the set through `compat/naturalist/MobParts` when a server level is made, if the field is there.

ServerCore 1.5.4 to 1.5.19 adds a set of the chunks with changes to send to `ServerChunkCache`, in the same
way. It empties the set in vanilla's `tickChunks`, which Tessellate replaces, so the set kept every changed
chunk in memory. `ServerChunkCacheMixin` replaces it with `compat/servercore/PendingBroadcasts`, and removes a
chunk when it sends the chunk's changes.

Jade, Simple Voice Chat and Create Aeronautics (`LaunchedPlungerServerHandlerMixin`) have mixins into
javac-named lambdas, so a release that renames them is recorded as failed. Simple Voice Chat's keepalive lambda is `$3` up to 2.6.26 and `$5` from 2.6.27;
the mixin names both. Simple Voice Chat reports its version as `1.21.1-2.6.24`, so its mixins set
`versionPrefix = "1.21.1-"`.

### FastSuite

FastSuite replaces the recipe manager. For a recipe type with 100 or more recipes, it has a thread pool
of its own try the recipes it knows to be thread-safe, waits for that, and then tries the others itself.
That gives correct results on region threads, but handing the search over takes longer than most
searches do, and regions already use the processors the pool needs.

On a region thread, the two mixins replace the calls to the pool with `RecipeIndex`. It files each
recipe under the items of the ingredient that accepts the fewest, and tries only those filed under an
item of the input. FastSuite 7, for newer Minecraft versions, works in a similar way. Everything else
is still FastSuite's: which recipes are thread-safe, trying the others after them, the order of the
results and its config. The main thread still uses the pool.

- Only the vanilla crafting, cooking and stonecutting classes are filed. A subclass can match what its
  ingredients do not say, so it is tried every time.
- NeoForge requires `getItems()` to be complete only of ingredients that are simple. "An iron sword,
  but not an undamaged one" lists no item and accepts damaged swords. A recipe is not filed under such
  an ingredient, and one that has no other is tried every time.
- In FastSuite's unsafe mode the pool also tries recipes of mods. Those can read the level, which on a
  thread of the pool waits for the main thread. Region threads try them themselves.

Tessellate's own `IngredientMixin` makes `Ingredient.getStackingIds` safe on several threads, with or
without FastSuite, which does the same.

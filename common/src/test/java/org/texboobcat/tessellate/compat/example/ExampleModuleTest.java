package org.texboobcat.tessellate.compat.example;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.texboobcat.tessellate.compat.patch.CompatModuleContract;
import org.texboobcat.tessellate.compat.patch.PatchLedger;
import org.texboobcat.tessellate.compat.patch.PatchRecord;
import org.texboobcat.tessellate.compat.patch.PatchTestKit;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.Probe;
import org.texboobcat.tessellate.compat.patch.RuntimeHooks;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Template tests for a new mod's module, run end to end on {@link ExampleModule}. Once a real
 * module is in {@code CompatModules}, {@code CompatModuleContractTest} runs the contract for it
 * (including the mixin config check skipped here); what is left to copy is a test per patch on a
 * stand-in, as below, and the mod's releases in {@code compat-audit.txt}.
 */
class ExampleModuleTest {

    private final ExampleModule module = new ExampleModule();

    @BeforeEach
    @AfterEach
    void reset() {
        PatchTestKit.resetLedger();
        Probe.reset();
    }

    @Test
    void theModuleKeepsTheContract() throws Throwable {
        CompatModuleContract.assertWellFormed(this.module);
        CompatModuleContract.assertAnchorMatches(this.module);
        CompatModuleContract.assertLoadsInIsolation(this.module);
    }

    @Test
    @Disabled("ExampleModule is a template and is not shipped; remove this line in a copy")
    void theModuleIsShipped() throws Throwable {
        // Registered in CompatModules and its anchor listed in tessellate.compat.mixins.json.
        // Without both, CompatModuleContractTest never sees the module and stays green.
        CompatModuleContract.assertShipped(this.module);
    }

    @Test
    void theTemplateIsNotShipped() {
        // Control for the disabled test above: it does fail for a module that is not shipped.
        AssertionError error = assertThrows(AssertionError.class,
            () -> CompatModuleContract.assertShipped(this.module));
        assertTrue(error.getMessage().contains("ExampleModule must be listed in CompatModules"),
            error.getMessage());
    }

    @Test
    void clearRunsUnderTheCachesLockAndNothingElseChanges() throws Throwable {
        // A stand-in with only what the patch looks for; never copy the mod's own class files.
        ClassNode cache = PatchTestKit.newClass(ExampleModule.WIDGET_CACHE.replace('.', '/'));
        PatchTestKit.defaultConstructor(cache);
        PatchTestKit.method(cache, Opcodes.ACC_PUBLIC, "clear", "()V").probe("clear").ret();
        PatchTestKit.method(cache, Opcodes.ACC_PUBLIC, "size", "()I").probe("size").ret();
        cache = PatchTestKit.finish(cache);
        ClassNode before = PatchTestKit.copy(cache);

        List<PatchRecord> records = PatchTestKit.applyAll(this.module.patches(), cache);

        records.forEach(PatchTestKit::assertApplied);
        PatchTestKit.assertOnlySynchronized(before, cache, "clear()V");
        PatchTestKit.StandInLoader loader = PatchTestKit.loader(cache);
        PatchTestKit.verify(cache, loader);
        Class<?> type = loader.load(ExampleModule.WIDGET_CACHE);
        Object instance = PatchTestKit.construct(type);
        PatchTestKit.invoke(type, "clear", instance);
        PatchTestKit.invoke(type, "size", instance);
        assertEquals(List.of("clear:true", "size:false"), Probe.hits().stream()
            .map(hit -> hit.label() + ":" + hit.holdsLock()).toList());
    }

    @Test
    void aChangedClassIsLeftAloneAndReported() {
        // The release renamed clear(): the patch fails and changes nothing.
        ClassNode cache = PatchTestKit.newClass(ExampleModule.WIDGET_CACHE.replace('.', '/'));
        PatchTestKit.method(cache, Opcodes.ACC_PUBLIC, "reset", "()V").ret();
        cache = PatchTestKit.finish(cache);
        ClassNode before = PatchTestKit.copy(cache);

        PatchTestKit.applyAll(this.module.patches(), cache).forEach(PatchTestKit::assertFailed);
        PatchTestKit.assertUnchanged(before, cache);
    }

    @Test
    void theRuntimeHookIsInstalledAndRecorded() {
        int installs = ExampleCompat.INSTALLS.get();

        RuntimeHooks.install(this.module, "1.1.0");

        PatchRecord record = PatchLedger.records().get(0);
        assertEquals(ExampleModule.LISTENER_ID, record.id());
        assertEquals(PatchRecord.Status.APPLIED, record.status());
        assertEquals(List.of("widget changes reported from region workers"), record.changes());
        assertEquals(installs + 1, ExampleCompat.INSTALLS.get());

        RuntimeHooks.install(this.module, "1.3.0");
        assertEquals("Example 1.3.0 is outside [1.0.0,1.2.0]", PatchLedger.records().get(0)
            .detail());
        assertTrue(PatchLedger.summary().get(0).startsWith("example 1.3.0: 0/1 applied"));
    }
}

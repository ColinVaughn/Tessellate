package org.texboobcat.tessellate.compat.sable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.texboobcat.tessellate.compat.patch.PatchLedger;
import org.texboobcat.tessellate.compat.patch.PatchRecord;
import org.texboobcat.tessellate.compat.patch.PatchTestKit;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.IsolatedLoader;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.Probe;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What {@link SableCompat#init} records for the plot-chunk resolver: disabled, unsupported
 * version, applied, or failed. The disabled and applied cases run in a fresh copy of Tessellate's
 * classes, because the disable switch is read once per class load and a registered resolver is
 * global.
 */
class SableCompatLedgerTest {

    private static final String RESOLVER = "sable.plot-chunks.worker-resolver";
    private static final String CONTAINER = "dev.ryanhcode.sable.api.sublevel.SubLevelContainer";

    @BeforeEach
    @AfterEach
    void clearLedger() {
        PatchTestKit.resetLedger();
        Probe.reset();
    }

    @Test
    void anOlderSableIsUnsupportedNotFailed() {
        SableCompat.init("1.0.3");

        assertEquals(List.of(new PatchRecord(RESOLVER, "sable", CONTAINER,
                PatchRecord.Status.UNSUPPORTED_VERSION, "Sable 1.0.3 is outside [1.0.4,2.0.6]",
                List.of())),
            PatchLedger.records());
        assertFalse(PatchLedger.records().get(0).isProblem());
        assertEquals("1.0.3", PatchLedger.modVersion("sable"));
        assertEquals(List.of("sable 1.0.3: 0/1 applied (" + RESOLVER + " unsupported version)"),
            PatchLedger.summary());
    }

    @Test
    void aNewerSableWithBuildMetadataIsUnsupported() {
        SableCompat.init("2.0.7+mc1.21.1");

        PatchRecord record = PatchLedger.records().get(0);
        assertEquals(PatchRecord.Status.UNSUPPORTED_VERSION, record.status());
        assertEquals("Sable 2.0.7+mc1.21.1 is outside [1.0.4,2.0.6]", record.detail());
    }

    @Test
    void aSupportedSableWithoutTheContainerApiFails() {
        // No Sable on the test classpath: the version is fine but SubLevelContainer is missing.
        SableCompat.init("2.0.6+mc1.21.1");

        PatchRecord record = PatchLedger.records().get(0);
        assertEquals(RESOLVER, record.id());
        assertEquals("sable", record.modId());
        assertEquals(CONTAINER, record.target());
        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertEquals("SubLevelContainer API not found: java.lang.ClassNotFoundException: "
            + CONTAINER, record.detail());
        assertEquals(List.of(), record.changes());
        assertTrue(record.isProblem());
        assertEquals(List.of("sable 2.0.6+mc1.21.1: 0/1 applied (" + RESOLVER + " failed)"),
            PatchLedger.summary());
    }

    @Test
    void theDisableSwitchWinsOverEverything() throws Throwable {
        for (String version : List.of("2.0.6", "9.9.9")) {
            List<String> records = PatchTestKit.withDisableSwitch("sable.*", loader -> {
                initIn(loader, version);
                return ledgerOf(loader);
            });

            assertEquals(List.of(RESOLVER + "|sable|" + CONTAINER + "|DISABLED||[]"), records,
                version);
        }
    }

    @Test
    void theExactResolverIdDisablesIt() throws Throwable {
        List<String> records = PatchTestKit.withDisableSwitch(RESOLVER, loader -> {
            initIn(loader, "2.0.6");
            return ledgerOf(loader);
        });

        assertEquals(List.of(RESOLVER + "|sable|" + CONTAINER + "|DISABLED||[]"), records);
    }

    @Test
    void withSablesContainerApiTheResolverIsRegisteredAndApplied() throws Throwable {
        String otherPatches = "sable.level-accelerator.*";
        List<String> records = PatchTestKit.withDisableSwitch(otherPatches, loader -> {
            loader.add(standInContainer());
            initIn(loader, "2.0.6");
            // Registered in this copy's resolver registry, so it asks the stand-in container.
            Class<?> resolvers =
                loader.load("org.texboobcat.tessellate.region.WorkerChunkResolvers");
            assertNull(PatchTestKit.invokeStatic(resolvers, "resolve", null, 3, 4, null));
            return ledgerOf(loader);
        });

        assertEquals(List.of(RESOLVER + "|sable|" + CONTAINER
            + "|APPLIED||[plot chunks readable from region workers]"), records);
        assertEquals(List.of("getContainer", "inBounds"),
            Probe.hits().stream().map(Probe.Hit::label).toList());
        assertEquals(List.of(), PatchLedger.records(), "the test's own ledger is untouched");
    }

    // SubLevelContainer's three public members SablePlotChunks looks up; nothing is in bounds.
    private static ClassNode standInContainer() {
        String name = CONTAINER.replace('.', '/');
        ClassNode node = PatchTestKit.newClass(name);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "getContainer",
                "(L" + SableStandIns.LEVEL + ";)L" + name + ";")
            .probe("getContainer").newObject(name).returnTop();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "inBounds", "(II)Z")
            .probe("inBounds").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "getChunk",
            "(L" + SableStandIns.CHUNK_POS + ";)L" + SableStandIns.LEVEL_CHUNK + ";").ret();
        return PatchTestKit.finish(node);
    }

    private static void initIn(IsolatedLoader loader, String version) throws Throwable {
        PatchTestKit.invokeStatic(loader.load(SableCompat.class.getName()), "init", version);
    }

    // The isolated ledger's records as "id|mod|target|STATUS|detail|changes".
    private static List<String> ledgerOf(IsolatedLoader loader) throws Throwable {
        List<?> records = PatchTestKit.isolatedRecords(loader);
        return records.stream().map(record -> {
            try {
                return String.join("|", String.valueOf(get(record, "id")),
                    String.valueOf(get(record, "modId")), String.valueOf(get(record, "target")),
                    String.valueOf(get(record, "status")), String.valueOf(get(record, "detail")),
                    String.valueOf(get(record, "changes")));
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }).toList();
    }

    private static Object get(Object record, String accessor) throws ReflectiveOperationException {
        return record.getClass().getMethod(accessor).invoke(record);
    }
}

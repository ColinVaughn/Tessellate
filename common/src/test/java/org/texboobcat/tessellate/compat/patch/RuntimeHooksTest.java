package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link RuntimeHooks#install}: what each hook of a module records, whatever the mod. Disabled
 * cases run in a fresh copy of Tessellate's classes, since the disable switch is read once.
 */
class RuntimeHooksTest {

    static final List<String> INSTALLED = new ArrayList<>();

    /** One hook per outcome an installer can have. */
    public static class FakeModule implements CompatModule {
        @Override
        public String modId() {
            return "fake";
        }

        @Override
        public String name() {
            return "Fake Mod";
        }

        @Override
        public String versions() {
            return "[1.0,2.0]";
        }

        @Override
        public List<ClassPatch> patches() {
            return List.of();
        }

        @Override
        public String anchorMixin() {
            return "org.texboobcat.tessellate.compat.mixin.FakeAnchorMixin";
        }

        @Override
        public List<RuntimeHook> runtimeHooks() {
            return List.of(
                new RuntimeHook("fake.api.works", "fake.Api", "Api not found", () -> {
                    INSTALLED.add("works");
                    return "listener registered";
                }),
                new RuntimeHook("fake.api.silent", "fake.Api", "Api not found", () -> null),
                new RuntimeHook("fake.api.missing-class", "fake.Api", "Api not found", () -> {
                    throw new ClassNotFoundException("fake.Api");
                }),
                new RuntimeHook("fake.api.linkage", "fake.Api", "Api changed", () -> {
                    throw new NoSuchMethodError("fake.Api.register");
                }),
                new RuntimeHook("fake.api.runtime", "fake.Api", "Api refused", () -> {
                    throw new IllegalStateException("too late");
                }));
        }
    }

    @BeforeEach
    @AfterEach
    void reset() {
        PatchTestKit.resetLedger();
        INSTALLED.clear();
    }

    @Test
    void eachHookIsAppliedOrFailsOnItsOwn() {
        RuntimeHooks.install(new FakeModule(), "1.5.0+mc1.21.1");

        assertEquals(List.of(
            "fake.api.linkage|fake.Api|FAILED|Api changed: java.lang.NoSuchMethodError: "
                + "fake.Api.register|[]",
            "fake.api.missing-class|fake.Api|FAILED|Api not found: "
                + "java.lang.ClassNotFoundException: fake.Api|[]",
            "fake.api.runtime|fake.Api|FAILED|Api refused: java.lang.IllegalStateException: "
                + "too late|[]",
            "fake.api.silent|fake.Api|APPLIED||[installed]",
            "fake.api.works|fake.Api|APPLIED||[listener registered]"), lines(PatchLedger.records()));
        assertEquals(List.of("works"), INSTALLED);
        assertEquals("1.5.0+mc1.21.1", PatchLedger.modVersion("fake"));
        assertEquals(List.of("fake 1.5.0+mc1.21.1: 2/5 applied (fake.api.linkage failed, "
            + "fake.api.missing-class failed, fake.api.runtime failed)"), PatchLedger.summary());
    }

    @Test
    void outsideTheModulesRangeNothingIsInstalled() {
        RuntimeHooks.install(new FakeModule(), "2.1");

        List<String> expected = new ArrayList<>();
        for (String id : List.of("linkage", "missing-class", "runtime", "silent", "works")) {
            expected.add("fake.api." + id + "|fake.Api|UNSUPPORTED_VERSION|Fake Mod 2.1 is "
                + "outside [1.0,2.0]|[]");
        }
        assertEquals(expected, lines(PatchLedger.records()));
        assertEquals(List.of(), INSTALLED);
    }

    @Test
    void anErrorThatIsNotALinkageErrorIsNotSwallowed() {
        CompatModule module = new FakeModule() {
            @Override
            public List<RuntimeHook> runtimeHooks() {
                return List.of(new RuntimeHook("fake.api.broken", "fake.Api", "Api not found",
                    () -> {
                        throw new AssertionError("a bug in the hook");
                    }));
            }
        };

        assertThrows(AssertionError.class, () -> RuntimeHooks.install(module, "1.0"));
    }

    @Test
    void theDisableSwitchWinsOverTheVersionAndInstallsNothing() throws Throwable {
        for (String version : List.of("1.0", "9.0")) {
            Isolated run = isolated("fake.api.works, fake.api.runtime", version);

            assertTrue(run.ledger().contains("fake.api.runtime|fake.Api|DISABLED||[]"),
                version + ": " + run.ledger());
            assertTrue(run.ledger().contains("fake.api.works|fake.Api|DISABLED||[]"),
                version + ": " + run.ledger());
            assertEquals(List.of(), run.installed(), version);
        }

        Isolated all = isolated("fake.*", "1.0");
        assertEquals(List.of("fake.api.linkage|fake.Api|DISABLED||[]",
                "fake.api.missing-class|fake.Api|DISABLED||[]",
                "fake.api.runtime|fake.Api|DISABLED||[]", "fake.api.silent|fake.Api|DISABLED||[]",
                "fake.api.works|fake.Api|DISABLED||[]"), all.ledger());
        assertEquals(List.of(), all.installed());
    }

    @Test
    void disablingOneHookLeavesTheOthersInstalled() throws Throwable {
        // Control for the test above: the isolated copy does see an installer that runs.
        Isolated run = isolated("fake.api.runtime", "1.0");

        assertEquals(List.of("works"), run.installed());
        assertTrue(run.ledger().contains("fake.api.works|fake.Api|APPLIED||[listener registered]"),
            run.ledger().toString());
        assertTrue(run.ledger().contains("fake.api.runtime|fake.Api|DISABLED||[]"),
            run.ledger().toString());
    }

    /** What a fresh copy of Tessellate recorded, and which installers it ran. */
    private record Isolated(List<String> ledger, List<String> installed) {
    }

    // Installs FakeModule in a fresh copy of Tessellate with the switch set.
    private static Isolated isolated(String disable, String version) throws Throwable {
        return PatchTestKit.withDisableSwitch(disable, loader -> {
            Class<?> test = loader.load(RuntimeHooksTest.class.getName());
            assertNotSame(RuntimeHooksTest.class, test, "the test class must be copied too");
            Object module = loader.load(FakeModule.class.getName()).getDeclaredConstructor()
                .newInstance();
            PatchTestKit.invokeStatic(loader.load(RuntimeHooks.class.getName()), "install",
                module, version);
            List<String> lines = new ArrayList<>();
            for (Object record : PatchTestKit.isolatedRecords(loader)) {
                lines.add(String.join("|", get(record, "id"), get(record, "target"),
                    get(record, "status"), get(record, "detail"), get(record, "changes")));
            }
            Field installed = test.getDeclaredField("INSTALLED");
            installed.setAccessible(true);
            List<String> ran = new ArrayList<>();
            ((List<?>) installed.get(null)).forEach(entry -> ran.add(String.valueOf(entry)));
            return new Isolated(lines, ran);
        });
    }

    private static List<String> lines(List<PatchRecord> records) {
        return records.stream().map(record -> String.join("|", record.id(), record.target(),
            record.status().name(), record.detail(), record.changes().toString())).toList();
    }

    private static String get(Object record, String accessor) throws ReflectiveOperationException {
        return String.valueOf(record.getClass().getMethod(accessor).invoke(record));
    }
}

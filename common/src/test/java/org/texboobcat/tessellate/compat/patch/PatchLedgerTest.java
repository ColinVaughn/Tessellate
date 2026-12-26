package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PatchLedgerTest {

    private static final String REQUIRED = "demo.events.batch";
    private static final String OPTIONAL = "demo.events.cache";

    private static final CompatModule DEMO = new CompatModule() {
        @Override
        public String modId() {
            return "demo";
        }

        @Override
        public String name() {
            return "Demo";
        }

        @Override
        public String versions() {
            return "[1.0,1.0]";
        }

        @Override
        public List<ClassPatch> patches() {
            return List.of();
        }

        @Override
        public String anchorMixin() {
            return "demo.Anchor";
        }

        @Override
        public List<String> requiredForParallel() {
            return List.of(REQUIRED);
        }
    };

    @BeforeEach
    @AfterEach
    void clearLedger() {
        PatchTestKit.resetLedger();
    }

    private static void record(String id, PatchRecord.Status status) {
        PatchLedger.modVersion("demo", "1.0");
        PatchLedger.record(new PatchRecord(id, "demo", "demo.Target", status, "", List.of()));
    }

    @Test
    void aModThatIsNotInstalledKeepsNothingSerial() {
        assertEquals(List.of(), PatchLedger.missingForParallel(List.of(DEMO)));
    }

    @Test
    void anAppliedOrNotYetLoadedRequirementAllowsParallelTicking() {
        record(REQUIRED, PatchRecord.Status.APPLIED);
        assertEquals(List.of(), PatchLedger.missingForParallel(List.of(DEMO)));

        record(REQUIRED, PatchRecord.Status.PENDING);
        assertEquals(List.of(), PatchLedger.missingForParallel(List.of(DEMO)));
    }

    @Test
    void aRequirementLeftOutForAnyReasonIsNamed() {
        for (PatchRecord.Status status : List.of(PatchRecord.Status.DISABLED,
                PatchRecord.Status.UNSUPPORTED_VERSION, PatchRecord.Status.FAILED)) {
            record(REQUIRED, status);

            assertEquals(List.of("Demo 1.0 (" + REQUIRED + " " + status.label() + ")"),
                PatchLedger.missingForParallel(List.of(DEMO)), status.name());
        }
    }

    @Test
    void otherPatchesAreNotRequired() {
        record(REQUIRED, PatchRecord.Status.APPLIED);
        record(OPTIONAL, PatchRecord.Status.DISABLED);

        assertEquals(List.of(), PatchLedger.missingForParallel(List.of(DEMO)));
    }

    @Test
    void theSummaryCountsPerMod() {
        PatchLedger.modVersion("sable", "2.0.6");
        PatchLedger.record(new PatchRecord("sable.a.b", "sable", "x", PatchRecord.Status.APPLIED,
            "", List.of()));
        PatchLedger.record(new PatchRecord("sable.c.d", "sable", "y", PatchRecord.Status.FAILED,
            "gone", List.of()));
        PatchLedger.record(new PatchRecord("sable.e.f", "sable", "z", PatchRecord.Status.PENDING,
            "", List.of()));
        assertEquals(List.of("sable 2.0.6: 1/3 applied, 1 not loaded yet (sable.c.d failed)"),
            PatchLedger.summary());
    }
}

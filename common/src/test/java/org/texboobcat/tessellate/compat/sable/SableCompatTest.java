package org.texboobcat.tessellate.compat.sable;

import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.compat.patch.PatchLedger;
import org.texboobcat.tessellate.compat.patch.PatchRecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class SableCompatTest {

    @Test
    void anUnsupportedSableIsNotReportedAsAFailure() {
        SableCompat.init("2.0.7");

        PatchRecord record = PatchLedger.records().stream()
            .filter(r -> r.id().equals(SableCompat.PLOT_RESOLVER_ID)).findFirst().orElseThrow();
        assertEquals(PatchRecord.Status.UNSUPPORTED_VERSION, record.status());
        assertFalse(record.isProblem());
    }
}

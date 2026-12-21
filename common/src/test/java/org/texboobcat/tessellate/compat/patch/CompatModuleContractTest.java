package org.texboobcat.tessellate.compat.patch;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.objectweb.asm.tree.ClassNode;
import org.texboobcat.tessellate.compat.sable.SableModule;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link CompatModuleContract} for every module in {@link CompatModules}: a newly registered mod is
 * checked with no test of its own.
 */
class CompatModuleContractTest {

    static Stream<Named<CompatModule>> modules() {
        return CompatModules.all().stream().map(module -> Named.of(module.modId(), module));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modules")
    void idsVersionsAndHooksAreWellFormed(CompatModule module) {
        CompatModuleContract.assertWellFormed(module);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modules")
    void theAnchorMixinAnchorsEveryPatchTarget(CompatModule module) throws IOException {
        CompatModuleContract.assertAnchorMatches(module);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modules")
    void theAnchorMixinIsInTheCompatMixinConfig(CompatModule module) throws IOException {
        CompatModuleContract.assertInMixinConfig(module);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modules")
    void theModuleIsShipped(CompatModule module) throws IOException {
        CompatModuleContract.assertShipped(module);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modules")
    void loadingTheModuleLoadsNoGameOrModClass(CompatModule module) throws Throwable {
        CompatModuleContract.assertLoadsInIsolation(module);
    }

    @Test
    void theRegistryReadsTheModuleList() {
        assertEquals(CompatModules.all(), PatchRegistry.modules());
        assertEquals(CompatModules.all().stream().flatMap(module -> module.patches().stream())
            .toList(), PatchRegistry.all());
    }

    @Test
    void everyAnchorInTheConfigBelongsToAModule() throws IOException {
        // An anchor without a module would have no patches: Mixin applies it for nothing.
        JsonObject config = CompatModuleContract.readConfig();
        String pkg = config.get("package").getAsString() + ".";
        List<String> anchors = CompatModules.all().stream().map(CompatModule::anchorMixin).toList();
        List<String> orphans = new ArrayList<>();
        for (String list : List.of("mixins", "client", "server")) {
            for (String entry : CompatModuleContract.names(config, list)) {
                ClassNode mixin = CompatModuleContract.readClass(pkg + entry);
                boolean compat = CompatModuleContract.annotation(mixin,
                    CompatModuleContract.COMPAT_MIXIN) != null;
                boolean empty = mixin.methods.stream().allMatch(m -> m.name.equals("<init>"));
                if (compat && empty && !anchors.contains(pkg + entry)) {
                    orphans.add(entry);
                }
            }
        }
        assertEquals(List.of(), orphans);
    }

    @Test
    void theContractCatchesAnAnchorNamedByClassLiteral() {
        // Mixin refuses to load a mixin class as an ordinary class, and the plugin reads
        // anchorMixin() while Mixin starts.
        AssertionError error = assertThrows(AssertionError.class,
            () -> CompatModuleContract.assertLoadsInIsolation(new AnchorByLiteral()));
        assertTrue(error.getMessage().contains("SableAnchorMixin"), error.getMessage());
    }

    /** Sable, but naming its anchor with a class literal instead of a string. */
    static final class AnchorByLiteral implements CompatModule {
        private final CompatModule sable = new SableModule();

        @Override
        public String modId() {
            return this.sable.modId();
        }

        @Override
        public String versions() {
            return this.sable.versions();
        }

        @Override
        public List<ClassPatch> patches() {
            return this.sable.patches();
        }

        @Override
        public String anchorMixin() {
            return org.texboobcat.tessellate.compat.mixin.SableAnchorMixin.class.getName();
        }
    }

    @Test
    void theContractCatchesAStrayAnchorTarget() {
        CompatModule sable = new SableModule();
        ClassPatch extra = ClassPatch.builder(sable.modId() + ".control.unanchored")
            .mod(sable.modId(), sable.versions())
            .target("dev.ryanhcode.sable.NotAnchored")
            .describe("control")
            .op(PatchOp.synchronize(MethodQuery.named("x"), Expect.exactly(1)))
            .build();
        CompatModule broken = new CompatModule() {
            @Override
            public String modId() {
                return sable.modId();
            }

            @Override
            public String versions() {
                return sable.versions();
            }

            @Override
            public List<ClassPatch> patches() {
                return Stream.concat(sable.patches().stream(), Stream.of(extra)).toList();
            }

            @Override
            public String anchorMixin() {
                return sable.anchorMixin();
            }
        };

        AssertionError error = assertThrows(AssertionError.class,
            () -> CompatModuleContract.assertAnchorMatches(broken));
        assertTrue(error.getMessage().contains("targets must be exactly the patched classes"),
            error.getMessage());
        assertFalse(CompatModuleContract.namespaces(broken).isEmpty());
    }
}

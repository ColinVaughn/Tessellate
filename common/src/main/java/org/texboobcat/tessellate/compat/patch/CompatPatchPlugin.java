package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinErrorHandler;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;
import org.spongepowered.asm.service.ServiceNotAvailableError;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Mixin plugin for {@code tessellate.compat.mixins.json}. Gates {@link CompatMixin}s by installed
 * mod version and checks their injectors ({@link InjectorCheck}), and runs each {@link ClassPatch}
 * right after Mixin applies its target's anchor mixin.
 *
 * Must not load any Minecraft or target-mod class: it runs during class transformation.
 * System property switches are in {@link PatchSwitches}.
 */
public final class CompatPatchPlugin implements IMixinConfigPlugin {

    private static final Logger LOGGER = LoggerFactory.getLogger("tessellate/patches");
    private static final String COMPAT_MIXIN = Type.getDescriptor(CompatMixin.class);

    // Keyed by target binary name.
    private final Map<String, List<ClassPatch>> pending = new ConcurrentHashMap<>();
    // Keyed by mixin binary name.
    private final Map<String, Boolean> mixinDecisions = new ConcurrentHashMap<>();
    private final Map<String, Optional<Marker>> markers = new ConcurrentHashMap<>();
    private final Map<String, InjectorCheck.Progress> injections = new ConcurrentHashMap<>();
    private final Set<String> anchors = ConcurrentHashMap.newKeySet();
    // Mixins Mixin could not apply to some target; a later target must not hide that.
    private final Set<String> broken = ConcurrentHashMap.newKeySet();
    private final Function<String, ClassNode> mixinReader;
    private boolean dump;

    public CompatPatchPlugin() {
        this(CompatPatchPlugin::readMixin);
    }

    // Tests read mixin classes without a Mixin service.
    CompatPatchPlugin(Function<String, ClassNode> mixinReader) {
        this.mixinReader = mixinReader;
    }

    @Override
    public void onLoad(String mixinPackage) {
        this.dump = PatchSwitches.dumpPatchedClasses();
        registerErrorHandler();
        for (CompatModule module : PatchRegistry.modules()) {
            this.anchors.add(module.anchorMixin());
            Optional<String> version = ModEnvironment.modVersion(module.modId());
            if (version.isPresent()) {
                PatchLedger.modVersion(module.modId(), version.get());
                // A disabled anchor never applies, so its patches would wait forever.
                String anchorOff = PatchSwitches.isDisabled(module.anchorId())
                    ? "its anchor mixin " + module.anchorId() + " is disabled" : null;
                for (ClassPatch patch : module.patches()) {
                    this.load(patch, version.get(), anchorOff);
                }
            }
        }
    }

    private void load(ClassPatch patch, String version, String anchorOff) {
        if (PatchSwitches.isDisabled(patch.id())) {
            PatchLedger.record(PatchRecord.of(patch, PatchRecord.Status.DISABLED, ""));
        } else if (anchorOff != null) {
            PatchLedger.record(PatchRecord.of(patch, PatchRecord.Status.DISABLED, anchorOff));
        } else if (!patch.versions().contains(version)) {
            PatchLedger.record(PatchRecord.of(patch, PatchRecord.Status.UNSUPPORTED_VERSION,
                patch.modId() + " " + version + " is outside " + patch.versions()));
            LOGGER.warn("tessellate: not applying {}: written for {} {}, found {}", patch.id(),
                patch.modId(), patch.versions(), version);
        } else {
            PatchLedger.record(PatchRecord.of(patch, PatchRecord.Status.PENDING, ""));
            this.pending.computeIfAbsent(patch.target(), target -> new ArrayList<>()).add(patch);
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return this.mixinDecisions.computeIfAbsent(mixinClassName,
            name -> this.decide(name, targetClassName));
    }

    // An anchor gets no ledger record of its own: its patches have theirs.
    private boolean decide(String mixinClassName, String targetClassName) {
        Optional<Marker> marker = this.marker(mixinClassName);
        if (marker.isEmpty()) {
            return true;
        }
        Marker compat = marker.get();
        Optional<String> version = ModEnvironment.modVersion(compat.modId());
        if (version.isEmpty()) {
            return false;
        }
        String id = compat.id(mixinClassName);
        PatchRecord.Status status = PatchRecord.Status.PENDING;
        String detail = "";
        if (PatchSwitches.isDisabled(id)) {
            status = PatchRecord.Status.DISABLED;
            LOGGER.info("tessellate: compat mixin {} disabled", id);
        } else if (!compat.covers(version.get())) {
            status = PatchRecord.Status.UNSUPPORTED_VERSION;
            detail = compat.modId() + " " + version.get() + " is outside " + compat.describe();
            LOGGER.warn("tessellate: not applying compat mixin {}: written for {} {}, found {}",
                id, compat.modId(), compat.describe(), version.get());
        }
        if (!this.anchors.contains(mixinClassName)) {
            PatchLedger.modVersion(compat.modId(), version.get());
            PatchLedger.record(new PatchRecord(id, compat.modId(), targetClassName, status, detail,
                List.of()));
        }
        return status == PatchRecord.Status.PENDING;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                         IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                          IMixinInfo mixinInfo) {
        try {
            this.verifyInjectors(targetClassName, targetClass, mixinClassName, mixinInfo);
        } catch (RuntimeException | LinkageError | ServiceNotAvailableError e) {
            // A failing check must neither crash the class load nor stop the patches below.
            LOGGER.warn("tessellate: could not check the injectors of compat mixin {}",
                mixinClassName, e);
        }
        List<ClassPatch> patches = this.pending.remove(targetClassName);
        if (patches == null) {
            return;
        }
        boolean changed = false;
        for (ClassPatch patch : patches) {
            PatchRecord record;
            try {
                record = patch.apply(targetClass);
            } catch (RuntimeException | LinkageError e) {
                // Letting this reach Mixin would abort the class load and crash the game.
                record = PatchRecord.failed(patch, e.toString());
            }
            PatchLedger.record(record);
            if (record.status() == PatchRecord.Status.APPLIED) {
                changed = true;
                LOGGER.info("tessellate: applied {} to {} ({})", patch.id(),
                    simpleName(targetClassName), String.join(", ", record.changes()));
            } else {
                LOGGER.error("tessellate: could not apply {} to {} {}: {}. That code keeps its "
                        + "original behaviour; parallel ticking may fall back to serial if it "
                        + "runs on a region thread.", patch.id(), patch.modId(),
                    PatchLedger.modVersion(patch.modId()), record.detail());
            }
        }
        if (changed && this.dump) {
            dump(targetClass);
        }
    }

    // See InjectorCheck.Progress for when a handler counts as missing.
    private void verifyInjectors(String targetClassName, ClassNode targetClass,
                                 String mixinClassName, IMixinInfo mixinInfo) {
        if (this.anchors.contains(mixinClassName) || this.broken.contains(mixinClassName)) {
            return;
        }
        Optional<Marker> marker = this.marker(mixinClassName);
        if (marker.isEmpty()) {
            return;
        }
        List<String> targets = mixinInfo.getTargetClasses().stream()
            .map(name -> name.replace('/', '.')).toList();
        InjectorCheck.Verdict verdict = this.injections
            .computeIfAbsent(mixinClassName, name -> new InjectorCheck.Progress())
            .add(targetClassName.replace('/', '.'), targetClass, mixinInfo.getClassNode(0), targets);
        String modId = marker.get().modId();
        String id = marker.get().id(mixinClassName);
        PatchLedger.record(injectorRecord(id, modId, simpleName(mixinClassName), verdict));
        if (verdict.status() == PatchRecord.Status.FAILED) {
            LOGGER.error("tessellate: compat mixin {} did not inject {} into {} {}", id,
                verdict.missing(), modId, PatchLedger.modVersion(modId));
        }
    }

    private static PatchRecord injectorRecord(String id, String modId, String mixinName,
                                              InjectorCheck.Verdict verdict) {
        String targets = String.join(", ", verdict.seen());
        String missing = String.join(", ", verdict.missing());
        return switch (verdict.status()) {
            case APPLIED -> new PatchRecord(id, modId, targets, PatchRecord.Status.APPLIED, "",
                List.of("mixin " + mixinName));
            case FAILED -> new PatchRecord(id, modId, targets, PatchRecord.Status.FAILED,
                "no injection point for " + missing, List.of());
            default -> new PatchRecord(id, modId, targets, PatchRecord.Status.PENDING,
                missing + " not injected yet; waiting for "
                    + String.join(", ", verdict.waitingFor()), List.of());
        };
    }

    /**
     * Records a compat mixin Mixin could not apply, such as one whose {@code @Shadow} is missing
     * from the installed release. The config is not {@code required}, so Mixin drops the mixin
     * from that target with a warning and goes on; without this it would stay pending.
     */
    void mixinFailed(String mixinClassName, String targetClassName, Throwable cause) {
        // Only mixins this plugin gated: a prepare error can come before that.
        Optional<Marker> marker = this.markers.getOrDefault(mixinClassName, Optional.empty());
        if (marker.isEmpty()) {
            return;
        }
        this.broken.add(mixinClassName);
        String id = marker.get().id(mixinClassName);
        PatchLedger.record(new PatchRecord(id, marker.get().modId(), targetClassName,
            PatchRecord.Status.FAILED, "Mixin could not apply it: " + cause, List.of()));
        LOGGER.error("tessellate: compat mixin {} could not be applied to {}; that code keeps its "
            + "original behaviour", id, targetClassName);
    }

    // Probing the service first keeps Mixins, whose initializer needs one, unloaded in tests.
    private static void registerErrorHandler() {
        try {
            MixinService.getService();
            Mixins.registerErrorHandlerClass(ErrorHandler.class.getName());
        } catch (ServiceNotAvailableError | LinkageError e) {
            LOGGER.debug("tessellate: no Mixin service; compat mixin errors are not recorded", e);
        }
    }

    /**
     * Records errors in this config's mixins without changing Mixin's action. Mixin creates it by
     * name, so it must stay public with a public no-argument constructor.
     */
    public static final class ErrorHandler implements IMixinErrorHandler {

        @Override
        public ErrorAction onPrepareError(IMixinConfig config, Throwable th, IMixinInfo mixin,
                                          ErrorAction action) {
            record(mixin, "", th);
            return action;
        }

        @Override
        public ErrorAction onApplyError(String targetClassName, Throwable th, IMixinInfo mixin,
                                        ErrorAction action) {
            record(mixin, targetClassName, th);
            return action;
        }

        private static void record(IMixinInfo mixin, String target, Throwable cause) {
            try {
                if (mixin != null && mixin.getConfig() != null
                    && mixin.getConfig().getPlugin() instanceof CompatPatchPlugin plugin) {
                    plugin.mixinFailed(mixin.getClassName(), target, cause);
                }
            } catch (RuntimeException | LinkageError e) {
                // Recording must not turn Mixin's warning into a crash.
                LOGGER.warn("tessellate: could not record a compat mixin error", e);
            }
        }
    }

    // Read once per mixin: shouldApplyMixin and every target's postApply ask again.
    private Optional<Marker> marker(String mixinClassName) {
        return this.markers.computeIfAbsent(mixinClassName,
            name -> Marker.of(this.mixinReader.apply(name)));
    }

    // Null when the class cannot be read; Mixin reports that itself.
    private static ClassNode readMixin(String mixinClassName) {
        try {
            return MixinService.getService().getBytecodeProvider().getClassNode(
                mixinClassName.replace('.', '/'));
        } catch (ClassNotFoundException | IOException e) {
            LOGGER.warn("tessellate: could not read compat mixin {}", mixinClassName, e);
            return null;
        }
    }

    record Marker(String modId, String versions, String versionPrefix) {

        static Optional<Marker> of(ClassNode mixin) {
            if (mixin == null || mixin.invisibleAnnotations == null) {
                return Optional.empty();
            }
            return mixin.invisibleAnnotations.stream()
                .filter(annotation -> COMPAT_MIXIN.equals(annotation.desc))
                .findFirst()
                .map(annotation -> new Marker(annotationValue(annotation, "mod", ""),
                    annotationValue(annotation, "versions", "*"),
                    annotationValue(annotation, "versionPrefix", "")));
        }

        /** Whether the installed version is in range, once {@link #versionPrefix} is removed. */
        boolean covers(String version) {
            if (this.versionPrefix.isEmpty()) {
                return VersionRange.parse(this.versions).contains(version);
            }
            return version.startsWith(this.versionPrefix) && VersionRange.parse(this.versions)
                .contains(version.substring(this.versionPrefix.length()));
        }

        String describe() {
            return this.versionPrefix + this.versions;
        }

        /** The id the ledger and the disable switch use: {@code <mod>.<simple class name>}. */
        String id(String mixinClassName) {
            return this.modId + "." + simpleName(mixinClassName);
        }
    }

    private static String annotationValue(AnnotationNode annotation, String key, String fallback) {
        if (annotation.values == null) {
            return fallback;
        }
        for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            if (key.equals(annotation.values.get(i))) {
                return String.valueOf(annotation.values.get(i + 1));
            }
        }
        return fallback;
    }

    private static String simpleName(String binaryName) {
        return binaryName.substring(binaryName.lastIndexOf('.') + 1);
    }

    private static void dump(ClassNode node) {
        try {
            // For reading with javap only: frames are written as they stand, and Mixin recomputes
            // them when it writes the class the JVM loads, so this file may not verify.
            ClassWriter writer = new ClassWriter(0);
            node.accept(writer);
            Path file = Path.of("tessellate-patch-dump", node.name + ".class");
            Files.createDirectories(file.getParent());
            Files.write(file, writer.toByteArray());
            LOGGER.info("tessellate: wrote patched {} to {}", node.name, file.toAbsolutePath());
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("tessellate: could not dump patched class {}", node.name, e);
        }
    }
}

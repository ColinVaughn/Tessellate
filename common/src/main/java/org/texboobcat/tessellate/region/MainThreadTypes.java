package org.texboobcat.tessellate.region;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntityType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

// Every source that can force an entity or block entity type onto the main thread: TessellateApi
// registrations (by type or by id), the local config lists, the remote compatibility rules and the
// tessellate:main_thread tags. Read on every entity tick by every worker, so the id sources are
// merged into one immutable snapshot with a per-type decision cache.
public final class MainThreadTypes {

    public static final TagKey<EntityType<?>> ENTITY_TAG =
        TagKey.create(Registries.ENTITY_TYPE, ResourceLocation.fromNamespaceAndPath("tessellate", "main_thread"));
    public static final TagKey<BlockEntityType<?>> BLOCK_ENTITY_TAG = TagKey.create(
        Registries.BLOCK_ENTITY_TYPE, ResourceLocation.fromNamespaceAndPath("tessellate", "main_thread"));

    public enum Source { API, CONFIG, REMOTE, TAG }

    // One forced type and why, for /tessellate compat. detail names the registering class for API.
    public record Entry(String kind, String id, Source source, String detail) {
    }

    // Registries are resolved on first use: config is applied before Minecraft is bootstrapped.
    private static final Kind<EntityType<?>> ENTITIES =
        new Kind<>("entity", () -> BuiltInRegistries.ENTITY_TYPE, ENTITY_TAG);
    private static final Kind<BlockEntityType<?>> BLOCK_ENTITIES =
        new Kind<>("block_entity", () -> BuiltInRegistries.BLOCK_ENTITY_TYPE, BLOCK_ENTITY_TAG);

    private MainThreadTypes() {
    }

    public static boolean requiresEntity(EntityType<?> type) {
        return ENTITIES.requires(Objects.requireNonNull(type, "type"));
    }

    public static boolean requiresBlockEntity(BlockEntityType<?> type) {
        return BLOCK_ENTITIES.requires(Objects.requireNonNull(type, "type"));
    }

    // Gates the per-level block-entity compatibility pass, so it must also see tagged types.
    public static boolean anyBlockEntityTypes() {
        return BLOCK_ENTITIES.any();
    }

    public static void registerEntity(EntityType<?> type, String caller) {
        ENTITIES.types.put(Objects.requireNonNull(type, "type"), caller);
    }

    public static void registerBlockEntity(BlockEntityType<?> type, String caller) {
        BLOCK_ENTITIES.types.put(Objects.requireNonNull(type, "type"), caller);
    }

    public static void registerEntityId(ResourceLocation id, String caller) {
        ENTITIES.addApiId(Objects.requireNonNull(id, "id"), caller);
    }

    public static void registerBlockEntityId(ResourceLocation id, String caller) {
        BLOCK_ENTITIES.addApiId(Objects.requireNonNull(id, "id"), caller);
    }

    public static void configureEntities(Collection<String> ids) {
        ENTITIES.setIds(Source.CONFIG, parseIds(ids));
    }

    public static void configureBlockEntities(Collection<String> ids) {
        BLOCK_ENTITIES.setIds(Source.CONFIG, parseIds(ids));
    }

    public static void configureRemoteEntities(Collection<String> ids) {
        ENTITIES.setIds(Source.REMOTE, parseIds(ids));
    }

    public static void configureRemoteBlockEntities(Collection<String> ids) {
        BLOCK_ENTITIES.setIds(Source.REMOTE, parseIds(ids));
    }

    public static List<Entry> describe() {
        List<Entry> entries = new ArrayList<>();
        ENTITIES.describe(entries);
        BLOCK_ENTITIES.describe(entries);
        return entries;
    }

    private static Set<ResourceLocation> parseIds(Collection<String> ids) {
        Objects.requireNonNull(ids, "ids");
        return ids.stream()
            .filter(Objects::nonNull)
            .map(ResourceLocation::tryParse)
            .filter(Objects::nonNull)
            .collect(Collectors.toUnmodifiableSet());
    }

    private static final class Kind<T> {
        private final String name;
        private final Supplier<Registry<T>> registry;
        private final TagKey<T> tag;
        private final Map<T, String> types = new ConcurrentHashMap<>();
        private final Map<ResourceLocation, String> apiIds = new ConcurrentHashMap<>();
        private volatile Set<ResourceLocation> configIds = Set.of();
        private volatile Set<ResourceLocation> remoteIds = Set.of();
        private volatile Rules<T> rules = new Rules<>(Set.of());

        private Kind(String name, Supplier<Registry<T>> registry, TagKey<T> tag) {
            this.name = name;
            this.registry = registry;
            this.tag = tag;
        }

        boolean requires(T type) {
            if (this.types.containsKey(type) || this.registry.get().wrapAsHolder(type).is(this.tag)) {
                return true;
            }
            return this.rules.decide(type, this.registry.get());
        }

        boolean any() {
            return !this.types.isEmpty() || !this.rules.ids().isEmpty()
                || this.registry.get().getTag(this.tag).map(set -> set.size() > 0).orElse(false);
        }

        void addApiId(ResourceLocation id, String caller) {
            this.apiIds.put(id, caller);
            rebuild();
        }

        void setIds(Source source, Set<ResourceLocation> ids) {
            if (source == Source.CONFIG) {
                this.configIds = ids;
            } else {
                this.remoteIds = ids;
            }
            rebuild();
        }

        // Registrations happen at startup and config or rule reloads, never per tick.
        private synchronized void rebuild() {
            Set<ResourceLocation> merged = new HashSet<>(this.apiIds.keySet());
            merged.addAll(this.configIds);
            merged.addAll(this.remoteIds);
            this.rules = new Rules<>(Set.copyOf(merged));
        }

        void describe(List<Entry> out) {
            this.types.forEach((type, caller) -> out.add(
                new Entry(this.name, String.valueOf(this.registry.get().getKey(type)), Source.API, caller)));
            this.apiIds.forEach((id, caller) -> out.add(new Entry(this.name, id.toString(), Source.API, caller)));
            this.configIds.forEach(id -> out.add(new Entry(this.name, id.toString(), Source.CONFIG, "")));
            this.remoteIds.forEach(id -> out.add(new Entry(this.name, id.toString(), Source.REMOTE, "")));
            this.registry.get().getTag(this.tag).ifPresent(set -> set.forEach(holder -> out.add(new Entry(
                this.name, holder.unwrapKey().map(key -> key.location().toString()).orElse("?"),
                Source.TAG, "#" + this.tag.location()))));
        }
    }

    // Called for every tick on every worker. computeIfAbsent locks the bin unless the key is its
    // first node, so read first and only build the decision on a miss.
    private record Rules<T>(Set<ResourceLocation> ids, ConcurrentMap<T, Boolean> decisions) {
        Rules(Set<ResourceLocation> ids) {
            this(ids, new ConcurrentHashMap<>());
        }

        boolean decide(T type, Registry<T> registry) {
            if (this.ids.isEmpty()) {
                return false;
            }
            Boolean cached = this.decisions.get(type);
            return cached != null ? cached
                : this.decisions.computeIfAbsent(type, candidate -> this.ids.contains(registry.getKey(candidate)));
        }
    }
}

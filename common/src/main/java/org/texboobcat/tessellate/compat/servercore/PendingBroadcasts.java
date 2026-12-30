package org.texboobcat.tessellate.compat.servercore;

import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import org.texboobcat.tessellate.compat.AddedFields;

import javax.annotation.Nullable;
import java.util.function.Predicate;

/**
 * ServerCore's set of chunks with changes to send. ServerCore clears it in vanilla's
 * {@code tickChunks}, which Tessellate replaces, so chunks must be removed there once sent. Regions
 * add chunks while they run.
 */
public final class PendingBroadcasts<T> extends ReferenceLinkedOpenHashSet<T> {

    private static final String FIELD = "servercore$requiresBroadcast";

    /** Replaces a new chunk source's set; null without ServerCore. */
    @Nullable
    public static <T> PendingBroadcasts<T> install(Object chunkSource, Class<?> declaring) {
        PendingBroadcasts<T> pending = new PendingBroadcasts<>();
        return AddedFields.replace(chunkSource, declaring, FIELD, ReferenceLinkedOpenHashSet.class,
            pending) ? pending : null;
    }

    @Override
    public synchronized boolean add(T chunk) {
        return super.add(chunk);
    }

    @Override
    public synchronized boolean remove(Object chunk) {
        return super.remove(chunk);
    }

    @Override
    public synchronized boolean removeIf(Predicate<? super T> filter) {
        return super.removeIf(filter);
    }

    @Override
    public synchronized void clear() {
        super.clear();
    }
}

package dev.ninetwofive.livetowns.storage;

import dev.ninetwofive.livetowns.domain.village.Village;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.NotNull;

/**
 * Stores villages.
 *
 * <p>Every method except {@link #shutdown(Collection)} returns immediately and does its work on a
 * background thread, so it is safe to call from any region or entity thread. Operations complete
 * in the order they were submitted: a save submitted after a delete never resurrects the village,
 * and a newer save never loses to an older one. Snapshots are taken when the operation runs, not
 * when it is submitted, so the newest state is always what gets written.</p>
 *
 * <p>Futures never complete on a region thread. To touch the world with a result, hop back with
 * the {@link dev.ninetwofive.livetowns.scheduler.TaskScheduler}.</p>
 */
public interface VillageRepository {

    /**
     * Everything read at startup.
     *
     * @param villages villages that loaded
     * @param problems one message per skipped village or dropped entry
     */
    record LoadResult(@NotNull List<VillageSnapshot> villages, @NotNull List<String> problems) {

        /** Copies the lists. */
        public LoadResult {
            villages = List.copyOf(villages);
            problems = List.copyOf(problems);
        }
    }

    /**
     * Outcome of a save.
     *
     * @param saved     villages written
     * @param failed    villages that could not be written; they stay dirty and are retried
     * @param elapsedMs time taken
     * @param errors    one message per failed village
     */
    record SaveResult(int saved, int failed, long elapsedMs, @NotNull List<String> errors) {

        /** Copies the list. */
        public SaveResult {
            Objects.requireNonNull(errors, "errors");
            errors = List.copyOf(errors);
        }

        /** An empty result. */
        public static final SaveResult NONE = new SaveResult(0, 0, 0, List.of());
    }

    /**
     * Reads every stored village.
     *
     * @return the villages and any problems; fails with {@link StorageException} if the database
     *         cannot be read at all
     */
    @NotNull CompletableFuture<LoadResult> loadAll();

    /**
     * Writes every village in {@code villages} that has unsaved changes and clears its dirty flag.
     * A village that fails to save is marked dirty again.
     *
     * @param villages candidates, usually every loaded village
     * @return what was written
     */
    @NotNull CompletableFuture<SaveResult> saveDirty(@NotNull Collection<Village> villages);

    /**
     * Writes a village whether or not it is dirty.
     *
     * @param village the village
     * @return what was written
     */
    @NotNull CompletableFuture<SaveResult> save(@NotNull Village village);

    /**
     * Deletes a village and all of its rows. Unregister the village first so no later save writes it
     * again.
     *
     * @param villageId the village
     * @return {@code true} if it was stored
     */
    @NotNull CompletableFuture<Boolean> delete(@NotNull UUID villageId);

    /**
     * Blocking final save for plugin shutdown: finishes every queued operation on the calling
     * thread, writes every dirty village in {@code villages}, refuses later operations and closes the
     * connection pool.
     *
     * @param villages villages to save
     * @return what the final save wrote
     */
    @NotNull SaveResult shutdown(@NotNull Collection<Village> villages);
}

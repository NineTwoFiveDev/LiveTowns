package dev.ninetwofive.livetowns.construction;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.jetbrains.annotations.NotNull;

/**
 * Shared per-window block placement budget: a server-wide cap and a cap per region thread.
 *
 * <p>Time is cut into windows of one builder cycle. The server-wide counter is a single atomic word
 * (window id and usage packed together) updated with CAS, so builders on different Folia region
 * threads never block each other. The per-region counter is thread-local: on Folia every region is
 * ticked by one thread at a time, so all builders that share a thread within a window share its
 * budget; on Paper everything runs on the main thread and the region cap equals a server cap.</p>
 */
public final class BlockBudget {

    private final LongSupplier window;
    private final AtomicLong server = new AtomicLong(pack(Long.MIN_VALUE & 0xFFFFFFFFL, 0));
    private final ThreadLocal<long[]> region = ThreadLocal.withInitial(() -> new long[] {Long.MIN_VALUE, 0});

    /**
     * @param window supplies the current window id (for example {@code nanoTime / cycleNanos})
     */
    public BlockBudget(@NotNull LongSupplier window) {
        this.window = window;
    }

    /**
     * Creates a budget whose windows are {@code intervalTicks} server ticks of wall-clock time.
     *
     * @param intervalTicks builder cycle in ticks, {@code >= 1}
     * @return the budget
     */
    public static @NotNull BlockBudget perCycle(int intervalTicks) {
        long nanos = Math.max(1, intervalTicks) * 50_000_000L;
        return new BlockBudget(() -> System.nanoTime() / nanos);
    }

    /**
     * Takes up to {@code requested} placements from the current window.
     *
     * @param requested placements wanted, {@code >= 0}
     * @param serverCap server-wide placements per window
     * @param regionCap placements per region thread per window
     * @return placements granted, between {@code 0} and {@code requested}
     */
    public int acquire(int requested, int serverCap, int regionCap) {
        if (requested <= 0) {
            return 0;
        }
        long now = window.getAsLong();
        long[] local = region.get();
        if (local[0] != now) {
            local[0] = now;
            local[1] = 0;
        }
        int wanted = (int) Math.min(requested, Math.max(0, regionCap - local[1]));
        if (wanted == 0) {
            return 0;
        }
        int windowKey = (int) now;
        while (true) {
            long current = server.get();
            int used = (int) current;
            int key = (int) (current >>> 32);
            if (key != windowKey) {
                used = 0;
            }
            int granted = Math.min(wanted, Math.max(0, serverCap - used));
            if (granted == 0) {
                return 0;
            }
            if (server.compareAndSet(current, pack(windowKey & 0xFFFFFFFFL, used + granted))) {
                local[1] += granted;
                return granted;
            }
        }
    }

    /**
     * Returns placements that were acquired but not used in the current window (for example because
     * a chunk was not loaded), so other builders can use them.
     *
     * @param unused placements to return, {@code >= 0}
     */
    public void release(int unused) {
        if (unused <= 0) {
            return;
        }
        long now = window.getAsLong();
        long[] local = region.get();
        if (local[0] == now) {
            local[1] = Math.max(0, local[1] - unused);
        }
        int windowKey = (int) now;
        while (true) {
            long current = server.get();
            if ((int) (current >>> 32) != windowKey) {
                return;
            }
            int used = Math.max(0, (int) current - unused);
            if (server.compareAndSet(current, pack(windowKey & 0xFFFFFFFFL, used))) {
                return;
            }
        }
    }

    private static long pack(long windowKey, int used) {
        return (windowKey << 32) | (used & 0xFFFFFFFFL);
    }
}

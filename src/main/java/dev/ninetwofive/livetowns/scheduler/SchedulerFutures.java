package dev.ninetwofive.livetowns.scheduler;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Helpers that bridge {@link TaskHandle}s and {@link CompletableFuture}s.
 */
final class SchedulerFutures {

    private SchedulerFutures() {
    }

    /**
     * Completes {@code future} with the supplier's result, or exceptionally with whatever it throws.
     */
    static <T> void complete(CompletableFuture<T> future, Supplier<T> supplier) {
        if (future.isDone()) {
            return;
        }
        try {
            future.complete(supplier.get());
        } catch (Throwable throwable) {
            future.completeExceptionally(throwable);
        }
    }

    /**
     * Cancels {@code future} if the scheduler rejected the task outright (for example after
     * shutdown), so callers never wait on a future that can never complete.
     */
    static void cancelIfRejected(CompletableFuture<?> future, TaskHandle handle, boolean shutdown) {
        if (shutdown && handle.isCancelled() && !future.isDone()) {
            future.cancel(false);
        }
    }
}

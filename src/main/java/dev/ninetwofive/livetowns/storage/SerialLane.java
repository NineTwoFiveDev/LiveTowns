package dev.ninetwofive.livetowns.storage;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Runs submitted jobs one at a time, in submission order, on a background pool. At most
 * one pool thread is busy with the lane at a time, so database writes never race each other and
 * the pool stays free for other async work while the lane is idle.
 */
final class SerialLane {

    private final Predicate<Runnable> background;
    private final Object monitor = new Object();
    private final Deque<Runnable> queue = new ArrayDeque<>();
    /** A drain has been handed to the background pool and has not started yet. */
    private boolean scheduled;
    /** The thread currently running queued jobs, if any. */
    private @Nullable Thread owner;
    private boolean closed;

    /**
     * @param background starts a runnable on a background thread; returns {@code false} if it was
     *                   rejected (the scheduler is shutting down)
     */
    SerialLane(@NotNull Predicate<Runnable> background) {
        this.background = Objects.requireNonNull(background, "background");
    }

    /**
     * Queues a job.
     *
     * @param job the job
     * @param <T> result type
     * @return completes with the job's result, or exceptionally with its exception or with a
     *         {@link StorageException} if the lane is closed
     */
    <T> @NotNull CompletableFuture<T> submit(@NotNull Callable<T> job) {
        Objects.requireNonNull(job, "job");
        CompletableFuture<T> future = new CompletableFuture<>();
        Runnable wrapped = () -> {
            try {
                future.complete(job.call());
            } catch (Throwable throwable) {
                future.completeExceptionally(throwable);
            }
        };
        boolean startDrain;
        synchronized (monitor) {
            if (closed) {
                future.completeExceptionally(new StorageException("The database is closed"));
                return future;
            }
            queue.addLast(wrapped);
            startDrain = owner == null && !scheduled;
            if (startDrain) {
                scheduled = true;
            }
        }
        if (startDrain && !background.test(this::drain)) {
            // The scheduler is shutting down; finish the work here rather than lose it.
            drain();
        }
        return future;
    }

    /**
     * Closes the lane and runs every queued job on the calling thread, after waiting for a job that is
     * already running elsewhere. A drain that was handed to the pool but never started (a scheduler
     * may drop pending tasks while a plugin disables) is not waited for. Returns once the lane is
     * empty.
     */
    void closeAndDrain() {
        boolean interrupted = false;
        synchronized (monitor) {
            closed = true;
            while (owner != null && owner != Thread.currentThread()) {
                try {
                    monitor.wait();
                } catch (InterruptedException exception) {
                    // Keep waiting: returning early would let the final save race a running write.
                    interrupted = true;
                }
            }
            owner = Thread.currentThread();
            scheduled = false;
        }
        runQueued();
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void drain() {
        synchronized (monitor) {
            if (owner != null) {
                return;
            }
            owner = Thread.currentThread();
            scheduled = false;
        }
        runQueued();
    }

    /** Runs jobs until the queue is empty, then gives up ownership. Caller must own the lane. */
    private void runQueued() {
        while (true) {
            Runnable next;
            synchronized (monitor) {
                next = queue.pollFirst();
                if (next == null) {
                    owner = null;
                    monitor.notifyAll();
                    return;
                }
            }
            next.run();
        }
    }
}

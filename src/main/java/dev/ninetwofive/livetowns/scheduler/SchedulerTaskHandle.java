package dev.ninetwofive.livetowns.scheduler;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Default {@link TaskHandle} implementation shared by every scheduler backend.
 *
 * <p>The handle is created <em>before</em> the task is submitted to the platform scheduler and
 * bound to the platform task afterwards. This closes the race where a task (for example an async
 * task scheduled with zero delay) starts executing, or is cancelled, before the platform call has
 * returned: a cancellation that happens before {@link #bind(PlatformTask)} is forwarded at bind
 * time, and the execution gate {@link #beginExecution()} refuses to run a cancelled task.</p>
 */
final class SchedulerTaskHandle implements TaskHandle {

    /**
     * Minimal view of a platform task (Bukkit's {@code BukkitTask} or Folia's {@code ScheduledTask}).
     */
    @FunctionalInterface
    interface PlatformTask {
        /** Cancels the underlying platform task. Must be idempotent. */
        void cancel();
    }

    private final boolean repeating;
    private final Consumer<SchedulerTaskHandle> onRetire;
    private final AtomicReference<PlatformTask> platformTask = new AtomicReference<>();
    private final AtomicBoolean retired = new AtomicBoolean();
    private volatile boolean cancelled;
    private volatile boolean done;

    /**
     * @param repeating whether the task runs at a fixed rate
     * @param onRetire  callback invoked exactly once when the handle is cancelled or completes, used
     *                  by the scheduler to stop tracking it
     */
    SchedulerTaskHandle(boolean repeating, Consumer<SchedulerTaskHandle> onRetire) {
        this.repeating = repeating;
        this.onRetire = Objects.requireNonNull(onRetire, "onRetire");
    }

    /**
     * Binds the platform task that backs this handle. If the handle was cancelled in the meantime the
     * platform task is cancelled immediately.
     *
     * @param task the platform task, or {@code null} if the platform rejected the submission (in
     *             which case the handle is marked cancelled)
     */
    void bind(PlatformTask task) {
        if (task == null) {
            cancel();
            return;
        }
        if (platformTask.compareAndSet(null, task) && cancelled) {
            task.cancel();
        }
    }

    /**
     * Gate checked by the scheduler right before the task body runs.
     *
     * @return {@code true} if the body may run, {@code false} if the task was cancelled
     */
    boolean beginExecution() {
        return !cancelled;
    }

    /**
     * Marks a one-shot task as finished and stops tracking it.
     */
    void complete() {
        if (!repeating) {
            done = true;
            retire();
        }
    }

    @Override
    public void cancel() {
        if (cancelled) {
            return;
        }
        cancelled = true;
        PlatformTask task = platformTask.get();
        if (task != null) {
            task.cancel();
        }
        retire();
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public boolean isDone() {
        return done;
    }

    @Override
    public boolean isRepeating() {
        return repeating;
    }

    private void retire() {
        if (retired.compareAndSet(false, true)) {
            onRetire.accept(this);
        }
    }

    @Override
    public String toString() {
        return "TaskHandle[repeating=" + repeating + ", cancelled=" + cancelled + ", done=" + done + ']';
    }
}

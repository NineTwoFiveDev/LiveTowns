package dev.ninetwofive.livetowns.scheduler;

/**
 * Platform-neutral handle to a task submitted through a {@link TaskScheduler}.
 *
 * <p>Handles are thread-safe. They may be cancelled from any thread, including from inside the
 * task's own body (the usual way for a repeating task to stop itself).</p>
 */
public interface TaskHandle {

    /**
     * Cancels the task. A one-shot task that has not started yet will never run; a repeating task
     * will not run again after its current execution (if any) finishes. Calling this more than once,
     * or after the task has completed, has no effect.
     */
    void cancel();

    /**
     * @return {@code true} if {@link #cancel()} was called, or the task was rejected because the
     *         scheduler was shut down or the target entity was already removed
     */
    boolean isCancelled();

    /**
     * @return {@code true} if this is a one-shot task that has finished executing (normally or
     *         exceptionally). Always {@code false} for repeating tasks.
     */
    boolean isDone();

    /**
     * @return {@code true} if this task was scheduled at a fixed rate
     */
    boolean isRepeating();
}

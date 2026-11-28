package dev.ninetwofive.livetowns.scheduler;

import java.util.Objects;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

/**
 * Factory for the platform-appropriate {@link TaskScheduler}.
 */
public final class TaskSchedulers {

    private TaskSchedulers() {
    }

    /**
     * Detects the running platform and creates the matching scheduler.
     *
     * @param plugin the owning plugin
     * @return a Folia scheduler on Folia, a Paper scheduler otherwise
     */
    public static @NotNull TaskScheduler create(@NotNull Plugin plugin) {
        return create(plugin, SchedulerPlatform.detect());
    }

    /**
     * Creates a scheduler for an explicit platform. Creating a {@link SchedulerPlatform#FOLIA}
     * scheduler on a server without the regionised scheduler API fails fast.
     *
     * @param plugin   the owning plugin
     * @param platform the platform to target
     * @return the scheduler
     */
    public static @NotNull TaskScheduler create(@NotNull Plugin plugin, @NotNull SchedulerPlatform platform) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(platform, "platform");
        return switch (platform) {
            case FOLIA -> new FoliaTaskScheduler(plugin);
            case PAPER -> new PaperTaskScheduler(plugin);
        };
    }
}

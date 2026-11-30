package com.unisage.backend.config;

/**
 * Work that must run on exactly one backend instance: every {@code @Scheduled} job, the
 * {@link DataInitializer} seed, and the startup sweeps that fail backup/restore runs left
 * RUNNING by a crash. With several replicas (Kubernetes HPA) only one pod sets
 * {@value #PROPERTY}=true; the others serve requests only. Unset means true, so a single
 * instance behaves as before.
 */
public final class SingletonTasks {

    public static final String PROPERTY = "app.singleton-tasks.enabled";

    /** SpEL for {@code @EventListener(condition = ...)} on startup listeners. */
    public static final String LISTENER_CONDITION =
            "@environment.getProperty('" + PROPERTY + "', 'true') == 'true'";

    private SingletonTasks() {
    }
}

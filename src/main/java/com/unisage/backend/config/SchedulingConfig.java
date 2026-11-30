package com.unisage.backend.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on every {@code @Scheduled} job, only on the instance that owns {@link SingletonTasks}. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = SingletonTasks.PROPERTY, havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}

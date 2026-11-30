package com.unisage.backend.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

import com.unisage.backend.repository.BackupRunRepository;
import com.unisage.backend.service.backup.BackupRunRecorder;

class SingletonTasksTest {

    private final ApplicationContextRunner schedulingRunner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfig.class);

    @Test
    void scheduling_isOnWhenPropertyUnset() {
        schedulingRunner.run(context ->
                assertThat(context).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
    }

    @Test
    void scheduling_isOffWhenDisabled() {
        schedulingRunner.withPropertyValues(SingletonTasks.PROPERTY + "=false").run(context ->
                assertThat(context).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class));
    }

    @Test
    void dataInitializer_isNotCreatedWhenDisabled() {
        new ApplicationContextRunner()
                .withUserConfiguration(DataInitializer.class)
                .withPropertyValues(SingletonTasks.PROPERTY + "=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(DataInitializer.class));
    }

    @Test
    void interruptedBackupSweep_runsWhenPropertyUnset() {
        BackupRunRepository repository = backupRunRepository();
        recorderRunner(repository).run(context -> {
            publishReady(context);
            verify(repository).findByStatus(any());
        });
    }

    @Test
    void interruptedBackupSweep_isSkippedWhenDisabled() {
        BackupRunRepository repository = backupRunRepository();
        recorderRunner(repository).withPropertyValues(SingletonTasks.PROPERTY + "=false").run(context -> {
            publishReady(context);
            verify(repository, never()).findByStatus(any());
        });
    }

    private static BackupRunRepository backupRunRepository() {
        BackupRunRepository repository = mock(BackupRunRepository.class);
        when(repository.findByStatus(any())).thenReturn(List.of());
        return repository;
    }

    private static ApplicationContextRunner recorderRunner(BackupRunRepository repository) {
        return new ApplicationContextRunner()
                .withBean(BackupRunRepository.class, () -> repository)
                .withBean(Clock.class, Clock::systemUTC)
                .withUserConfiguration(BackupRunRecorder.class);
    }

    private static void publishReady(AssertableApplicationContext context) {
        context.publishEvent(new ApplicationReadyEvent(
                new SpringApplication(), new String[0], context.getSourceApplicationContext(), Duration.ZERO));
    }
}

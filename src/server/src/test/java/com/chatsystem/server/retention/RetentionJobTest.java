package com.chatsystem.server.retention;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.Scheduled;

class RetentionJobTest {
    final RetentionService service = mock(RetentionService.class);
    final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(RetentionService.class, () -> service)
            .withUserConfiguration(RetentionJob.class);

    @Test void explicitOptInDelegatesBothSweepsWithoutChangingTheirTransactions() {
        when(service.cleanupExpiredRecords()).thenReturn(new RetentionService.RecordCounts(0, 0, 0, 0));
        when(service.purgeDeletedAccounts()).thenReturn(new RetentionService.PurgeCounts(0, 0));
        runner.withPropertyValues("chatsystem.retention.enabled=true").run(context -> {
            assertEquals(1, context.getBeansOfType(RetentionJob.class).size());
            context.getBean(RetentionJob.class).sweep();
        });
        var order = inOrder(service);
        order.verify(service).cleanupExpiredRecords();
        order.verify(service).purgeDeletedAccounts();
    }

    @Test void missingToggleDoesNotCreateTheJob() {
        runner.run(context -> assertTrue(context.getBeansOfType(RetentionJob.class).isEmpty()));
        verifyNoInteractions(service);
    }

    @Test void falseToggleDoesNotCreateOrExecuteTheJob() {
        runner.withPropertyValues("chatsystem.retention.enabled=false").run(context ->
                assertTrue(context.getBeansOfType(RetentionJob.class).isEmpty()));
        verifyNoInteractions(service);
    }

    @Test void intervalAndInitialDelayCanBeConfigured() throws Exception {
        var schedule = RetentionJob.class.getMethod("sweep").getAnnotation(Scheduled.class);
        assertEquals("${chatsystem.retention.fixed-delay-ms:3600000}", schedule.fixedDelayString());
        assertEquals("${chatsystem.retention.initial-delay-ms:60000}", schedule.initialDelayString());
    }

    @Test void failureIsPropagatedRatherThanLoggedAsSuccessfulCleanup() {
        when(service.cleanupExpiredRecords()).thenThrow(new IllegalStateException("DB unavailable"));
        assertThrows(IllegalStateException.class, () -> new RetentionJob(service).sweep());
        verify(service, never()).purgeDeletedAccounts();
    }
}

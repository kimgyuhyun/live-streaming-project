package com.livestream.notification;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NotificationSchedulerTest {

    @Test
    @DisplayName("should not publish when no notification was created")
    void publishesOnlyCreated() {
        var now = LocalDateTime.of(2026, 12, 24, 1, 23);
        var mapper = mock(NotificationMapper.class);
        var service = mock(NotificationService.class);
        var publisher = mock(NotificationPublisher.class);
        when(mapper.databaseNow()).thenReturn(now);
        when(mapper.findPending(now.minusMinutes(10))).thenReturn(List.of(41L, 42L));
        when(service.create(41)).thenReturn(0);
        when(service.create(42)).thenReturn(1);

        new NotificationScheduler(mapper, service, publisher).run();

        verify(publisher).publish(42);
        verifyNoMoreInteractions(publisher);
    }
}

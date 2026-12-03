package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

class ViewerCountSchedulerTest {

    @Nested
    @DisplayName("ViewerCountScheduler.run")
    class Run {

        @Test
        @DisplayName("should schedule viewer aggregation every three seconds")
        void schedulesAggregationEveryThreeSeconds() throws Exception {
            Scheduled schedule = ViewerCountScheduler.class.getDeclaredMethod("run").getAnnotation(Scheduled.class);

            assertThat(schedule.timeUnit().toMillis(schedule.fixedRate())).isEqualTo(3000L);
        }
    }
}

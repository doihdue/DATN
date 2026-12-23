package com.demo.be.scheduler;

import com.demo.be.repository.LabOrderRepository;
import com.demo.be.repository.QueueTicketRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EndOfDaySchedulerTest {

    @Mock private QueueTicketRepository queueTicketRepository;
    @Mock private LabOrderRepository labOrderRepository;

    @InjectMocks
    private EndOfDayScheduler scheduler;

    @Test
    void closeBefore_cancelsOnlyPreviousDays_fromStartOfGivenDay() {
        LocalDate today = LocalDate.of(2026, 12, 20);

        scheduler.closeBefore(today);

        // Ngày làm việc bắt đầu 07:00: chỉ định trước 07:00 sáng nay thuộc ngày làm việc hôm trước
        verify(labOrderRepository).cancelUnfinishedBefore(LocalDateTime.of(2026, 12, 20, 7, 0));
        verify(queueTicketRepository).cancelUnfinishedBefore(eq(today), eq(EndOfDayScheduler.UNFINISHED_TICKET_STATUSES));
    }

    @Test
    void skippedAndFinishedTickets_areNotTouched() {
        assertThat(EndOfDayScheduler.UNFINISHED_TICKET_STATUSES)
                .containsExactlyInAnyOrder("WAITING", "CALLED", "IN_PROGRESS", "WAITING_FOR_RESULTS", "RESULTS_READY")
                .doesNotContain("SKIPPED", "COMPLETED", "CANCELLED");
    }

    @Test
    void runDaily_swallowsErrors_soSchedulerKeepsRunning() {
        when(labOrderRepository.cancelUnfinishedBefore(any())).thenThrow(new RuntimeException("DB down"));

        scheduler.runDaily();

        verify(queueTicketRepository, never()).cancelUnfinishedBefore(any(), any());
    }
}

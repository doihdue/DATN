package com.demo.be.service;

import com.demo.be.dto.dashboard.WaitPredictionAccuracyDto;
import com.demo.be.model.QueueTicket;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class WaitTimeEstimatorTest {

    private static final LocalTime NOW = LocalTime.of(9, 0);

    private static QueueTicket ticket(long id, String status, int priority, LocalTime checkIn) {
        return QueueTicket.builder().id(id).ticketNumber("P101-" + id).status(status)
                .priorityScore(priority).checkInTime(checkIn).build();
    }

    @Test
    void waitingTicketsFollowCallOrder_andAccumulateConsultTime() {
        List<QueueTicket> tickets = List.of(
                ticket(1, "WAITING", 0, LocalTime.of(8, 0)),
                ticket(2, "WAITING", 30, LocalTime.of(8, 30)), // ưu tiên cao hơn -> lên đầu
                ticket(3, "WAITING", 0, LocalTime.of(8, 10)));

        WaitTimeEstimator.RoomForecast f = WaitTimeEstimator.compute(tickets, 10, 0, 15, NOW, null);

        assertThat(f.tickets().get(2L).aheadCount()).isZero();
        assertThat(f.tickets().get(2L).waitMinutes()).isZero();
        assertThat(f.tickets().get(1L).aheadCount()).isEqualTo(1);
        assertThat(f.tickets().get(1L).waitMinutes()).isEqualTo(10);
        assertThat(f.tickets().get(3L).waitMinutes()).isEqualTo(20);
        assertThat(f.tickets().get(3L).expectedCallTime()).isEqualTo(LocalTime.of(9, 20));
        assertThat(f.tickets().get(3L).baselineMinutes()).isEqualTo(30); // 2 người × 15 phút cấu hình
        assertThat(f.newcomerWaitMinutes()).isEqualTo(30);
    }

    @Test
    void addsRemainingTimeOfCurrentPatient_calledPatient_andResultReviews() {
        QueueTicket examining = ticket(10, "IN_PROGRESS", 0, LocalTime.of(8, 0));
        examining.setStartTime(NOW.minusMinutes(4)); // đã khám 4/10 phút -> còn 6
        List<QueueTicket> tickets = List.of(
                examining,
                ticket(11, "CALLED", 0, LocalTime.of(8, 5)),           // +10
                ticket(12, "RESULTS_READY", 0, LocalTime.of(7, 50)),   // +10 × 0.4 = 4
                ticket(13, "WAITING_FOR_RESULTS", 0, LocalTime.of(7, 40)), // không tính
                ticket(14, "COMPLETED", 0, LocalTime.of(7, 30)),       // không tính
                ticket(15, "WAITING", 0, LocalTime.of(8, 20)));

        WaitTimeEstimator.RoomForecast f = WaitTimeEstimator.compute(tickets, 10, 0, 15, NOW, null);

        assertThat(f.tickets().get(15L).waitMinutes()).isEqualTo(20);
        assertThat(f.tickets()).containsOnlyKeys(15L);
    }

    @Test
    void overrunningConsultationStillCountsAtLeastOneMinute() {
        QueueTicket examining = ticket(10, "IN_PROGRESS", 0, LocalTime.of(8, 0));
        examining.setStartTime(NOW.minusMinutes(40));
        List<QueueTicket> tickets = List.of(examining, ticket(15, "WAITING", 0, LocalTime.of(8, 20)));

        assertThat(WaitTimeEstimator.compute(tickets, 10, 0, 15, NOW, null).tickets().get(15L).waitMinutes())
                .isEqualTo(1);
    }

    @Test
    void waitsForShiftStart_andDiscountsNoShows() {
        List<QueueTicket> tickets = List.of(
                ticket(1, "WAITING", 0, LocalTime.of(8, 0)),
                ticket(2, "WAITING", 0, LocalTime.of(8, 1)),
                ticket(3, "WAITING", 0, LocalTime.of(8, 2)));

        WaitTimeEstimator.RoomForecast f = WaitTimeEstimator.compute(tickets, 10, 0.2, 15, NOW, LocalTime.of(9, 30));

        assertThat(f.tickets().get(1L).waitMinutes()).isEqualTo(30);
        assertThat(f.tickets().get(3L).waitMinutes()).isEqualTo(30 + 16); // 2 × 10 × (1 − 0.2)
    }

    @Test
    void consultEstimateShrinksTowardConfiguredValue() {
        assertThat(WaitTimeEstimator.blendWithPrior(List.of(), 15)).isEqualTo(15);
        // 5 mẫu trung vị 25 + trọng số cấu hình 5 -> trung bình 20
        assertThat(WaitTimeEstimator.blendWithPrior(List.of(20.0, 25.0, 25.0, 30.0, 60.0), 15)).isEqualTo(20);
        // Nhiều mẫu thì gần với dữ liệu thật
        List<Double> many = java.util.Collections.nCopies(45, 8.0);
        assertThat(WaitTimeEstimator.blendWithPrior(many, 18)).isCloseTo(9.0, within(1e-9));
    }

    @Test
    void accuracyComparesPredictionWithActualWait() {
        QueueTicket a = QueueTicket.builder().estimatedWaitingMinutes(10).baselineWaitingMinutes(30).actualWaitingMinutes(12).build();
        QueueTicket b = QueueTicket.builder().estimatedWaitingMinutes(20).baselineWaitingMinutes(15).actualWaitingMinutes(10).build();
        QueueTicket notCalled = QueueTicket.builder().estimatedWaitingMinutes(5).build();

        WaitPredictionAccuracyDto acc = DashboardService.calculatePredictionAccuracy(List.of(a, b, notCalled));

        assertThat(acc.getSampleCount()).isEqualTo(2);
        assertThat(acc.getMeanAbsoluteError()).isEqualTo(6.0);          // (2 + 10) / 2
        assertThat(acc.getMeanError()).isEqualTo(4.0);                  // (-2 + 10) / 2
        assertThat(acc.getBaselineMeanAbsoluteError()).isEqualTo(11.5); // (18 + 5) / 2
        assertThat(acc.getWithinToleranceRate()).isEqualTo(50.0);
    }
}

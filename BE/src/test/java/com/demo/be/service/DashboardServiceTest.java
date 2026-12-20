package com.demo.be.service;

import com.demo.be.model.QueueTicket;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DashboardServiceTest {

    private static QueueTicket ticket(LocalTime checkIn, LocalTime call, Integer estimated) {
        return QueueTicket.builder().status("WAITING")
                .checkInTime(checkIn).callTime(call).estimatedWaitingMinutes(estimated).build();
    }

    @Test
    void thoiGianChoTrungBinh_chiTinhSoThucDo_khongTronSoUocTinh() {
        List<QueueTicket> tickets = List.of(
                ticket(LocalTime.of(8, 0), LocalTime.of(8, 10), 30),   // thực tế 10 phút
                ticket(LocalTime.of(8, 5), LocalTime.of(8, 35), 5),    // thực tế 30 phút
                ticket(LocalTime.of(8, 20), null, 90));                // chưa được gọi: bỏ qua

        assertThat(DashboardService.calculateAverageWaitMinutes(tickets)).isEqualTo(20.0);
    }

    @Test
    void thoiGianChoTrungBinh_chiCoSoUocTinh_traVeNull() {
        List<QueueTicket> tickets = List.of(ticket(LocalTime.of(8, 0), null, 25));

        assertThat(DashboardService.calculateAverageWaitMinutes(tickets)).isNull();
    }

    @Test
    void tyLeQuaHen_tinhTrenSoLichDaDenHan() {
        // 2 quá hẹn trên 8 lịch đã đến hạn = 25%, dù tổng số lịch (kể cả huỷ, chưa tới giờ) lớn hơn nhiều
        assertThat(DashboardService.calculateNoShowRate(2, 8)).isEqualTo(25.0);
        assertThat(DashboardService.calculateNoShowRate(0, 0)).isEqualTo(0.0);
    }
}

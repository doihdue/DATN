package com.demo.be.scheduler;

import com.demo.be.service.AppointmentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Định kỳ chuyển các lịch hẹn đã qua hết ca khám mà bệnh nhân không đến check-in
 * sang trạng thái "Đã quá hẹn" (NO_SHOW).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AppointmentNoShowScheduler {

    private final AppointmentService appointmentService;

    @Scheduled(cron = "${appointment.no-show-cron:0 */5 * * * ?}")
    public void markNoShowAppointments() {
        try {
            appointmentService.markOverdueAppointmentsAsNoShow(null);
        } catch (Exception e) {
            log.warn("-> [SCHEDULER] Lỗi khi đánh dấu lịch hẹn quá hẹn: {}", e.getMessage());
        }
    }
}

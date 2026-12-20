package com.demo.be.email.event;

import lombok.Builder;
import lombok.Getter;

import java.time.LocalTime;

/**
 * Bệnh nhân sắp đến lượt khám (còn ít người đứng trước trong hàng đợi).
 * Chỉ chứa dữ liệu đã chụp sẵn trong transaction để listener AFTER_COMMIT không phải lazy-load entity.
 */
@Getter
@Builder
public class QueueTurnApproachingEvent {
    private final Long ticketId;
    private final String toEmail;
    private final String patientName;
    private final String ticketNumber;
    private final String roomNumber;
    private final String roomName;
    private final Integer floor;
    private final String doctorName;
    private final int aheadCount;
    // Dự báo từ WaitTimeEstimator lúc phát sự kiện; null nếu không dự báo được
    private final Integer estimatedWaitMinutes;
    private final LocalTime expectedCallTime;
}

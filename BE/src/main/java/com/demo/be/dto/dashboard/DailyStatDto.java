package com.demo.be.dto.dashboard;

import lombok.*;

import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DailyStatDto {
    private LocalDate date;
    private String dayOfWeek;
    private long totalTickets;
    private long completedExaminations;
    private long missedTickets; // Vé nhỡ lượt hoặc đã huỷ (SKIPPED + CANCELLED)
    private Double avgWaitingMinutes; // null = chưa có dữ liệu
    private long totalAppointments;
    private long cancelledAppointments;
    private long noShowAppointments;
}

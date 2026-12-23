package com.demo.be.dto.response;

import lombok.*;

import java.time.LocalDate;

/** Số giờ đã xếp của một bác sĩ trong một tuần (Thứ 2 – Chủ nhật). */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DoctorWorkloadResponse {

    private Long doctorId;
    private String doctorName;
    private LocalDate weekStart;
    private LocalDate weekEnd;
    private Double hours;
    private Integer maxHours;
}

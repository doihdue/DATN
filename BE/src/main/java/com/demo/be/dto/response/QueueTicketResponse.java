package com.demo.be.dto.response;

import lombok.*;

import java.time.LocalDate;
import java.time.LocalTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QueueTicketResponse {

    private Long id;
    private Long patientId;
    private String ticketNumber;
    private LocalDate ticketDate;
    private String patientName;
    private String patientPhone;
    private Integer patientYearOfBirth;
    private LocalDate patientDob;
    private String patientGender;
    private Boolean isEmergency;
    private Boolean hasAppointment;
    private Integer priorityScore;
    private String status; // WAITING, CALLED, IN_PROGRESS, COMPLETED, SKIPPED, CANCELLED
    private LocalTime checkInTime;
    private LocalTime callTime;
    private LocalTime startTime;
    private LocalTime endTime;
    // Vé đang chờ: số phút còn phải chờ tính tại thời điểm trả về; vé khác: dự đoán đã lưu
    private Integer estimatedWaitingMinutes;
    private LocalTime expectedCallTime;          // Giờ dự kiến được gọi (chỉ có với vé đang chờ)
    private Integer initialEstimatedWaitingMinutes; // Dự đoán đã lưu lúc lấy số
    private Integer actualWaitingMinutes;        // Thời gian chờ thực tế (sau khi được gọi)
    private String notes;

    // Room info
    private Long examinationRoomId;
    private String roomNumber;
    private String roomName;

    // Doctor info
    private Long doctorId;
    private String doctorName;
    private String specialtyName;
}

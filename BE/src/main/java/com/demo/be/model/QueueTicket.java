package com.demo.be.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "queue_tickets")
public class QueueTicket {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "ticket_number", nullable = false, length = 50)
    private String ticketNumber;

    @Column(name = "ticket_date")
    private java.time.LocalDate ticketDate;

    @Column(name = "patient_name", length = 150)
    private String patientName;

    @Column(name = "patient_phone", length = 20)
    private String patientPhone;

    @Column(name = "patient_year_of_birth")
    private Integer patientYearOfBirth;

    @Column(name = "patient_dob")
    private java.time.LocalDate patientDob;

    @org.hibernate.annotations.Nationalized
    @Column(name = "patient_gender", length = 20)
    private String patientGender;

    @Column(name = "is_emergency")
    @Builder.Default
    private Boolean isEmergency = false;

    @Column(name = "has_appointment")
    @Builder.Default
    private Boolean hasAppointment = false;

    @Column(name = "notes", length = 500)
    private String notes;

    @Column(name = "priority_score")
    @Builder.Default
    private Integer priorityScore = 0;

    @Column(name = "status", length = 50)
    private String status;

    @Column(name = "check_in_time")
    private LocalTime checkInTime;

    @Column(name = "call_time")
    private LocalTime callTime;

    @Column(name = "start_time")
    private LocalTime startTime;

    @Column(name = "end_time")
    private LocalTime endTime;

    // Số phút chờ dự đoán tại thời điểm estimatedAt (lúc lấy số, hoặc lúc chuyển phòng / đưa lại hàng đợi / chuyển cấp cứu).
    // Giữ nguyên giá trị này để so với thời gian chờ thực tế, đánh giá độ chính xác của mô hình dự đoán.
    @Column(name = "estimated_waiting_minutes")
    private Integer estimatedWaitingMinutes;

    // Thời điểm đưa ra dự đoán estimatedWaitingMinutes
    @Column(name = "estimated_at")
    private LocalTime estimatedAt;

    // Dự đoán theo công thức cũ (số người chờ × thời gian khám cấu hình của bác sĩ), dùng làm mốc so sánh
    @Column(name = "baseline_waiting_minutes")
    private Integer baselineWaitingMinutes;

    // Thời gian chờ thực tế = giờ được gọi lần đầu - estimatedAt (null khi chưa được gọi)
    @Column(name = "actual_waiting_minutes")
    private Integer actualWaitingMinutes;

    // Đã gửi email báo "sắp đến lượt" cho vé này chưa (null coi như chưa gửi)
    @Column(name = "turn_reminder_sent")
    @Builder.Default
    private Boolean turnReminderSent = false;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "patient_id")
    private Patient patient;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "doctor_id")
    private Doctor doctor;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "examination_room_id")
    private ExaminationRoom examinationRoom;

    // Ca trực mà vé vãng lai (không gắn lịch hẹn) đang chiếm 1 chỗ.
    // Null với vé đi từ lịch hẹn (lịch hẹn đã giữ chỗ lúc đặt) và với vé đã huỷ (đã trả chỗ).
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "slot_work_schedule_id")
    private WorkSchedule slotSchedule;

    @OneToOne(mappedBy = "queueTicket", fetch = FetchType.LAZY)
    private Appointment appointment;

    @OneToOne(mappedBy = "queueTicket", fetch = FetchType.LAZY)
    private MedicalRecord medicalRecord;
}

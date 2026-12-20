package com.demo.be.realtime;

import com.demo.be.dto.response.QueueEventMessage;
import com.demo.be.model.Doctor;
import com.demo.be.model.ExaminationRoom;
import com.demo.be.model.QueueTicket;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Phát sự kiện thời gian thực qua WebSocket STOMP.
 * <ul>
 *   <li>Chỉ gửi SAU KHI transaction commit: màn hình nhận sự kiện rồi gọi API sẽ luôn đọc được dữ liệu mới.
 *       Nếu transaction rollback thì không gửi gì.</li>
 *   <li>Các kênh đều công khai (TV sảnh chờ) nên tên bệnh nhân luôn được che: "Nguyễn Văn Hùng" -> "Nguyễn V. Hùng".</li>
 *   <li>Lỗi gửi WebSocket không bao giờ làm hỏng nghiệp vụ, chỉ ghi log.</li>
 * </ul>
 */
@Slf4j
public final class RealtimeBroadcast {

    /** Kênh toàn phòng khám: mọi thay đổi trạng thái vé khám. */
    public static final String CLINIC_TOPIC = "/topic/queue/clinic";
    /** Kênh xét nghiệm: chỉ định mới, tiếp nhận mẫu, có kết quả, huỷ. */
    public static final String LAB_TOPIC = "/topic/lab";
    /** Kênh cũ (chuỗi sự kiện đơn giản), giữ lại để không đổi hành vi đã có. */
    public static final String LEGACY_QUEUE_TOPIC = "/topic/queue";

    private RealtimeBroadcast() {
    }

    /** Kênh riêng của một phòng khám. */
    public static String roomTopic(Long roomId) {
        return "/topic/queue/room/" + roomId;
    }

    /** Bí danh ngắn của kênh phòng (theo tài liệu thiết kế). */
    public static String roomAliasTopic(Long roomId) {
        return "/topic/room/" + roomId;
    }

    /** Chạy sau khi transaction hiện tại commit; không có transaction thì chạy ngay. */
    public static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    /** Gửi một thông điệp tới kênh (sau commit, nuốt lỗi). */
    public static void send(SimpMessagingTemplate template, String destination, Object payload) {
        if (template == null) return;
        afterCommit(() -> {
            try {
                template.convertAndSend(destination, payload);
            } catch (Exception e) {
                log.warn("Không thể gửi sự kiện WebSocket tới {}: {}", destination, e.getMessage());
            }
        });
    }

    /** Sự kiện đổi trạng thái vé: gửi kênh toàn phòng khám và kênh của phòng. */
    public static void ticketEvent(SimpMessagingTemplate template, String eventType, QueueTicket ticket, String message) {
        if (ticket == null) return;
        QueueEventMessage event;
        try {
            // Dựng sự kiện ngay trong transaction (còn đọc được quan hệ lazy), gửi sau khi commit
            ExaminationRoom room = ticket.getExaminationRoom();
            Doctor doctor = ticket.getDoctor();
            event = QueueEventMessage.builder()
                    .eventType(eventType)
                    .ticketId(ticket.getId())
                    .ticketNumber(ticket.getTicketNumber())
                    .patientName(maskName(ticket.getPatientName()))
                    .roomId(room != null ? room.getId() : null)
                    .roomNumber(room != null ? room.getRoomNumber() : null)
                    .doctorName(doctor != null ? doctor.getFullName() : null)
                    .status(ticket.getStatus())
                    .priorityScore(ticket.getPriorityScore())
                    .message(message)
                    .build();
        } catch (Exception e) {
            log.warn("Không dựng được sự kiện WebSocket cho vé {}: {}", ticket.getId(), e.getMessage());
            return;
        }
        send(template, CLINIC_TOPIC, event);
        if (event.getRoomId() != null) {
            send(template, roomTopic(event.getRoomId()), event);
            send(template, roomAliasTopic(event.getRoomId()), event);
        }
    }

    /** Sự kiện xét nghiệm: gửi kênh xét nghiệm. */
    public static void labEvent(SimpMessagingTemplate template, String eventType, QueueTicket ticket,
                                Long medicalRecordId, Long labOrderId, String status) {
        LabEventMessage event = LabEventMessage.builder()
                .eventType(eventType)
                .labOrderId(labOrderId)
                .medicalRecordId(medicalRecordId)
                .ticketId(ticket != null ? ticket.getId() : null)
                .roomId(ticket != null && ticket.getExaminationRoom() != null ? ticket.getExaminationRoom().getId() : null)
                .status(status)
                .build();
        send(template, LAB_TOPIC, event);
    }

    /** Ẩn tên đệm để hiển thị nơi công cộng: "Nguyễn Văn Hùng" -> "Nguyễn V. Hùng". */
    public static String maskName(String name) {
        if (name == null || name.isBlank()) return "";
        String[] parts = name.trim().split("\\s+");
        if (parts.length == 1) return parts[0];
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i == 0 || i == parts.length - 1) {
                sb.append(parts[i]).append(" ");
            } else {
                sb.append(parts[i].charAt(0)).append(". ");
            }
        }
        return sb.toString().trim();
    }
}

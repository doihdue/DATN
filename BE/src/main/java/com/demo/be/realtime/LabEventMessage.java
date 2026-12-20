package com.demo.be.realtime;

import lombok.*;

import java.time.LocalDateTime;

// Sự kiện xét nghiệm gửi qua WebSocket: màn kỹ thuật viên tải lại danh sách, màn khám bệnh tải lại kết quả của đúng vé
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LabEventMessage {

    private String eventType; // LAB_ORDERS_SENT, LAB_ORDER_PROCESSING, LAB_RESULT_UPDATED, LAB_ORDER_CANCELLED
    private Long labOrderId;
    private Long medicalRecordId;
    private Long ticketId;
    private Long roomId;
    private String status;
    @Builder.Default
    private LocalDateTime timestamp = LocalDateTime.now();
}

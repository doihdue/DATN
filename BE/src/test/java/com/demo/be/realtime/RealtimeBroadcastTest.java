package com.demo.be.realtime;

import com.demo.be.dto.response.QueueEventMessage;
import com.demo.be.model.ExaminationRoom;
import com.demo.be.model.QueueTicket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class RealtimeBroadcastTest {

    private final SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);

    private QueueTicket ticket() {
        return QueueTicket.builder().id(11L).ticketNumber("P101-005").patientName("Nguyễn Văn Hùng")
                .status("CALLED").examinationRoom(ExaminationRoom.builder().id(1L).roomNumber("P.101").build()).build();
    }

    @AfterEach
    void clearSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void ticketEvent_sendsToClinicRoomAndAliasTopics_withMaskedName() {
        RealtimeBroadcast.ticketEvent(template, "TICKET_CALLED", ticket(), "Mời vào phòng");

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(template).convertAndSend(eq("/topic/queue/clinic"), payload.capture());
        verify(template).convertAndSend(eq("/topic/queue/room/1"), any(Object.class));
        verify(template).convertAndSend(eq("/topic/room/1"), any(Object.class));
        QueueEventMessage event = (QueueEventMessage) payload.getValue();
        assertThat(event.getPatientName()).isEqualTo("Nguyễn V. Hùng");
        assertThat(event.getTicketId()).isEqualTo(11L);
        assertThat(event.getStatus()).isEqualTo("CALLED");
        assertThat(event.getTimestamp()).isNotNull();
    }

    @Test
    void insideTransaction_sendsOnlyAfterCommit_andNothingOnRollback() {
        TransactionSynchronizationManager.initSynchronization();

        RealtimeBroadcast.ticketEvent(template, "TICKET_CALLED", ticket(), null);
        verify(template, never()).convertAndSend(anyString(), any(Object.class));

        // Rollback: chỉ gọi afterCompletion, không gọi afterCommit -> không gửi
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verify(template, never()).convertAndSend(anyString(), any(Object.class));

        // Commit: gửi đủ 3 kênh
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(template, times(3)).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void sendError_isSwallowed_soBusinessFlowIsNotAffected() {
        doThrow(new RuntimeException("broker down")).when(template).convertAndSend(anyString(), any(Object.class));

        RealtimeBroadcast.labEvent(template, "LAB_RESULT_UPDATED", ticket(), 21L, 31L, "COMPLETED");

        verify(template).convertAndSend(eq("/topic/lab"), any(Object.class));
    }

    @Test
    void maskName_hidesMiddleNames() {
        assertThat(RealtimeBroadcast.maskName("Hoàng Minh Tuấn")).isEqualTo("Hoàng M. Tuấn");
        assertThat(RealtimeBroadcast.maskName("An")).isEqualTo("An");
        assertThat(RealtimeBroadcast.maskName(null)).isEmpty();
    }
}

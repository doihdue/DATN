package com.demo.be.service;

import com.demo.be.dto.request.SendLabOrdersRequest;
import com.demo.be.exception.BadRequestException;
import com.demo.be.model.QueueTicket;
import com.demo.be.repository.*;
import com.demo.be.security.AccessGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Chưa gọi số thì không được chỉ định cận lâm sàng (chặn khám chen hàng). */
@ExtendWith(MockitoExtension.class)
class LabOrderCallGuardTest {

    @Mock private LabOrderRepository labOrderRepository;
    @Mock private LabServiceRepository labServiceRepository;
    @Mock private MedicalRecordRepository medicalRecordRepository;
    @Mock private QueueTicketRepository queueTicketRepository;
    @Mock private PatientRepository patientRepository;
    @Mock private DoctorRepository doctorRepository;
    @Mock private UserRepository userRepository;
    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private AccessGuard accessGuard;
    @Mock private StaffShiftRepository staffShiftRepository;

    @InjectMocks
    private LabOrderService service;

    @Test
    void sendLabOrders_ticketNotCalledYet_isRejected() {
        QueueTicket waiting = QueueTicket.builder().id(12L).ticketNumber("P101-009").status("WAITING").build();
        when(queueTicketRepository.findById(12L)).thenReturn(Optional.of(waiting));
        SendLabOrdersRequest request = new SendLabOrdersRequest();
        request.setQueueTicketId(12L);

        assertThatThrownBy(() -> service.sendLabOrders(request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("chưa được gọi vào khám");
        verify(labOrderRepository, never()).save(any());
        assertThat(waiting.getStatus()).isEqualTo("WAITING");
    }
}

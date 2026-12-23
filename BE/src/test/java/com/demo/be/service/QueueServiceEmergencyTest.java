package com.demo.be.service;

import com.demo.be.dto.response.QueueTicketResponse;
import com.demo.be.exception.BadRequestException;
import com.demo.be.model.*;
import com.demo.be.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Đặt / huỷ ưu tiên cấp cứu ở bàn gọi số (chống bấm nhầm). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QueueServiceEmergencyTest {

    @Mock private QueueTicketRepository queueTicketRepository;
    @Mock private ExaminationRoomRepository examinationRoomRepository;
    @Mock private DoctorRepository doctorRepository;
    @Mock private PatientRepository patientRepository;
    @Mock private UserRepository userRepository;
    @Mock private WorkScheduleService workScheduleService;
    @Mock private AppointmentRepository appointmentRepository;
    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private com.demo.be.security.AccessGuard accessGuard;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock(answer = org.mockito.Answers.RETURNS_MOCKS) private WaitTimeEstimator waitTimeEstimator;

    @InjectMocks
    private QueueService service;

    private QueueTicket ticket;

    @BeforeEach
    void setUp() {
        ExaminationRoom room = ExaminationRoom.builder().id(1L).roomNumber("P.101").roomName("Phòng khám Nội 1").build();
        ticket = QueueTicket.builder()
                .id(100L)
                .ticketNumber("P101-005")
                .ticketDate(LocalDate.now())
                .examinationRoom(room)
                .patientName("Trần Thị Mai")
                .status("WAITING")
                .priorityScore(20)
                .checkInTime(LocalTime.of(8, 0))
                .isEmergency(false)
                .build();
        when(queueTicketRepository.findById(100L)).thenReturn(Optional.of(ticket));
        when(queueTicketRepository.save(any(QueueTicket.class))).thenAnswer(inv -> inv.getArgument(0));

        Authentication auth = mock(Authentication.class);
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getName()).thenReturn("doctor_hung");
        SecurityContext ctx = mock(SecurityContext.class);
        when(ctx.getAuthentication()).thenReturn(auth);
        SecurityContextHolder.setContext(ctx);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void setThenCancel_restoresOriginalScore() {
        service.setEmergency(100L);
        assertThat(ticket.getIsEmergency()).isTrue();
        assertThat(ticket.getPriorityScore()).isEqualTo(120);

        QueueTicketResponse res = service.cancelEmergency(100L, "Bấm nhầm");

        assertThat(ticket.getIsEmergency()).isFalse();
        assertThat(ticket.getPriorityScore()).isEqualTo(20);
        assertThat(ticket.getNotes()).contains("Huỷ cấp cứu").contains("doctor_hung").contains("Bấm nhầm");
        assertThat(res).isNotNull();
        verify(accessGuard, times(2)).assertDoctorWorksInRoom(ticket.getExaminationRoom());
    }

    @Test
    void cancel_keepsExistingNotes() {
        ticket.setIsEmergency(true);
        ticket.setPriorityScore(150);
        ticket.setNotes("[Chuyển từ P.102 -> P.101: quá tải]");

        service.cancelEmergency(100L, "Đánh giá lại, không nguy kịch");

        assertThat(ticket.getPriorityScore()).isEqualTo(50);
        assertThat(ticket.getNotes()).startsWith("[Chuyển từ P.102").contains("Đánh giá lại");
    }

    @Test
    void cancel_scoreNeverNegative() {
        ticket.setIsEmergency(true);
        ticket.setPriorityScore(60);

        service.cancelEmergency(100L, "Bấm nhầm");

        assertThat(ticket.getPriorityScore()).isZero();
    }

    @Test
    void cancel_allowedForSkippedTicket() {
        ticket.setIsEmergency(true);
        ticket.setPriorityScore(100);
        ticket.setStatus("SKIPPED");

        service.cancelEmergency(100L, "Bấm nhầm");

        assertThat(ticket.getIsEmergency()).isFalse();
        assertThat(ticket.getStatus()).isEqualTo("SKIPPED");
    }

    @Test
    void cancel_rejectsNonEmergencyTicket() {
        assertThatThrownBy(() -> service.cancelEmergency(100L, "Bấm nhầm"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("không ở trạng thái cấp cứu");
        verify(queueTicketRepository, never()).save(any());
    }

    @Test
    void cancel_rejectsCalledTicket() {
        ticket.setIsEmergency(true);
        ticket.setPriorityScore(120);
        ticket.setStatus("CALLED");

        assertThatThrownBy(() -> service.cancelEmergency(100L, "Bấm nhầm"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("chưa được gọi");
        assertThat(ticket.getIsEmergency()).isTrue();
        assertThat(ticket.getPriorityScore()).isEqualTo(120);
    }

    @Test
    void cancel_requiresReason() {
        ticket.setIsEmergency(true);
        ticket.setPriorityScore(120);

        assertThatThrownBy(() -> service.cancelEmergency(100L, "   "))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("lý do");
        assertThat(ticket.getIsEmergency()).isTrue();
    }

    @Test
    void cancel_checksRoomPermissionFirst() {
        ticket.setIsEmergency(true);
        ticket.setPriorityScore(120);
        doThrow(new BadRequestException("Bạn không trực phòng này"))
                .when(accessGuard).assertDoctorWorksInRoom(ticket.getExaminationRoom());

        assertThatThrownBy(() -> service.cancelEmergency(100L, "Bấm nhầm"))
                .isInstanceOf(BadRequestException.class);
        assertThat(ticket.getIsEmergency()).isTrue();
    }
}

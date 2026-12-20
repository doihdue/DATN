package com.demo.be.service;

import com.demo.be.dto.request.CheckInRequest;
import com.demo.be.dto.response.MyTicketStatusResponse;
import com.demo.be.dto.response.QueueTicketResponse;
import com.demo.be.exception.BadRequestException;
import com.demo.be.model.*;
import com.demo.be.repository.*;
import com.demo.be.service.QueueService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class QueueServiceCheckInTest {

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
    // Dự đoán thời gian chờ có test riêng (WaitTimeEstimatorTest); ở đây chỉ cần trả về kết quả rỗng
    @Mock(answer = org.mockito.Answers.RETURNS_MOCKS) private WaitTimeEstimator waitTimeEstimator;

    @InjectMocks
    private QueueService service;

    private ExaminationRoom room;
    private Doctor morningDoctor;
    private Doctor afternoonDoctor;
    private Patient patient;

    @BeforeEach
    void setUp() {
        room = ExaminationRoom.builder().id(3L).roomNumber("P.101").build();
        morningDoctor = Doctor.builder().id(1L).fullName("BS. Ca Trước").build();
        afternoonDoctor = Doctor.builder().id(2L).fullName("BS. Ca Hiện Tại").build();
        patient = Patient.builder().id(10L).fullName("Nguyễn Văn Nam").emergencyContactPhone("0901234567").build();
    }

    private CheckInRequest request(String name) {
        return CheckInRequest.builder()
                .patientName(name)
                .patientPhone("0901234567")
                .examinationRoomId(room.getId())
                .build();
    }

    private WorkSchedule shift(Doctor doctor, LocalTime start, LocalTime end, String status) {
        return WorkSchedule.builder().doctor(doctor).examinationRoom(room)
                .workDate(LocalDate.now()).startTime(start).endTime(end).status(status).build();
    }

    // Phòng có 1 ca đang diễn ra (của afternoonDoctor)
    private void stubRoomWithCurrentShift() {
        LocalTime now = LocalTime.now();
        // Giữ ca trong cùng một ngày: cộng / trừ giờ gần nửa đêm sẽ quay vòng và làm ca "đã kết thúc"
        LocalTime start = now.isBefore(LocalTime.of(0, 30)) ? LocalTime.MIDNIGHT : now.minusMinutes(30);
        LocalTime end = now.isAfter(LocalTime.of(22, 29)) ? LocalTime.MAX : now.plusMinutes(90);
        when(examinationRoomRepository.findByIdForUpdate(room.getId())).thenReturn(Optional.of(room));
        when(workScheduleService.findOnDutySchedule(eq(room.getId()), any(), any()))
                .thenReturn(Optional.of(shift(afternoonDoctor, start, end, "AVAILABLE")));
    }

    private void stubSaveTicket() {
        when(queueTicketRepository.save(any(QueueTicket.class))).thenAnswer(inv -> {
            QueueTicket t = inv.getArgument(0);
            t.setId(500L);
            return t;
        });
    }

    @Test
    void assignsDoctorOfCurrentShift_notTheFirstShiftOfTheDay() {
        // Tránh ca bị tràn qua nửa đêm khi cộng/trừ giờ
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 4 && now.getHour() <= 21);

        when(examinationRoomRepository.findByIdForUpdate(room.getId())).thenReturn(Optional.of(room));
        when(workScheduleService.findOnDutySchedule(eq(room.getId()), any(), any()))
                .thenReturn(Optional.of(shift(afternoonDoctor, now.minusMinutes(30), now.plusHours(2), "AVAILABLE")));
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        stubSaveTicket();

        QueueTicketResponse res = service.checkIn(request("Nguyễn Văn Nam"));

        assertThat(res.getDoctorId()).isEqualTo(afternoonDoctor.getId());
    }

    @Test
    void rejectsRoomWithoutRemainingShiftToday() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 4);

        when(examinationRoomRepository.findByIdForUpdate(room.getId())).thenReturn(Optional.of(room));
        when(workScheduleService.findOnDutySchedule(eq(room.getId()), any(), any()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.checkIn(request("Nguyễn Văn Nam")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("không còn ca trực");
        verify(queueTicketRepository, never()).save(any());
    }

    @Test
    void rejectsSecondActiveTicketForSamePatientToday() {
        stubRoomWithCurrentShift();
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        QueueTicket existing = QueueTicket.builder().id(1L).ticketNumber("P101-002")
                .examinationRoom(room).status("WAITING").build();
        when(queueTicketRepository.findPatientActiveTickets(any(), eq(10L), any()))
                .thenReturn(List.of(existing));

        assertThatThrownBy(() -> service.checkIn(request("Nguyễn Văn Nam")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("đã có số P101-002");
        verify(queueTicketRepository, never()).save(any());
    }

    @Test
    void nextTicketNumberFollowsHighestIssuedNumber_soTransferredTicketsDoNotCauseDuplicates() {
        stubRoomWithCurrentShift();
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        // P101-002 đã chuyển sang phòng khác: phòng chỉ còn 2 vé, nhưng số 003 đã được cấp
        when(queueTicketRepository.findTicketNumbersByDateAndPrefix(any(), eq("P101-")))
                .thenReturn(List.of("P101-001", "P101-002", "P101-003"));
        stubSaveTicket();

        QueueTicketResponse res = service.checkIn(request("Nguyễn Văn Nam"));

        assertThat(res.getTicketNumber()).isEqualTo("P101-004");
    }

    @Test
    void familyMemberSharingPhone_getsOwnPatientRecord_andParentNameIsUntouched() {
        stubRoomWithCurrentShift();
        Patient parent = Patient.builder().id(10L).fullName("Nguyễn Văn Nam").emergencyContactPhone("0901234567").build();
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(parent));
        when(patientRepository.save(any(Patient.class))).thenAnswer(inv -> {
            Patient p = inv.getArgument(0);
            p.setId(11L);
            return p;
        });
        stubSaveTicket();

        QueueTicketResponse res = service.checkIn(request("Nguyễn Bé Na"));

        ArgumentCaptor<Patient> created = ArgumentCaptor.forClass(Patient.class);
        verify(patientRepository).save(created.capture());
        assertThat(created.getValue().getFullName()).isEqualTo("Nguyễn Bé Na");
        assertThat(parent.getFullName()).isEqualTo("Nguyễn Văn Nam");
        assertThat(res.getPatientId()).isEqualTo(11L);
    }

    // ================= Bệnh nhân tự lấy số online & kiểm tra lịch hẹn =================

    // Lưu vé và cho phép tra lại đúng vé vừa lưu theo số vé (selfCheckIn trả về trạng thái phiếu)
    private QueueTicket[] stubSaveAndLookupTicket() {
        QueueTicket[] holder = new QueueTicket[1];
        when(queueTicketRepository.save(any(QueueTicket.class))).thenAnswer(inv -> {
            QueueTicket t = inv.getArgument(0);
            t.setId(500L);
            holder[0] = t;
            return t;
        });
        when(queueTicketRepository.findByTicketNumberAndTicketDate(anyString(), any()))
                .thenAnswer(inv -> Optional.ofNullable(holder[0]));
        return holder;
    }

    @Test
    void selfCheckIn_ignoresPrivilegedFields_andDoesNotEditExistingPatient() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25))); // ca giả lập kéo dài tới now + 90 phút
        stubRoomWithCurrentShift();
        patient.setDateOfBirth(LocalDate.of(1985, 3, 3));
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        QueueTicket[] saved = stubSaveAndLookupTicket();

        CheckInRequest req = request("Nguyễn Văn Nam");
        req.setPatientId(99L);
        req.setDoctorId(morningDoctor.getId());
        req.setAppointmentId(7L);
        req.setIsEmergency(true);
        req.setPatientDob(LocalDate.of(1990, 1, 1));

        MyTicketStatusResponse res = service.selfCheckIn(req);

        QueueTicket ticket = saved[0];
        assertThat(ticket.getIsEmergency()).isFalse();
        assertThat(ticket.getHasAppointment()).isFalse();
        assertThat(ticket.getPriorityScore()).isZero();
        assertThat(ticket.getDoctor()).isEqualTo(afternoonDoctor);
        assertThat(ticket.getPatient()).isSameAs(patient);
        // Hồ sơ có sẵn không bị sửa ngày sinh qua endpoint công khai
        assertThat(patient.getDateOfBirth()).isEqualTo(LocalDate.of(1985, 3, 3));
        verify(patientRepository, never()).findById(any());
        verify(patientRepository, never()).save(any());
        verifyNoInteractions(appointmentRepository);
        // Người chưa đăng nhập chỉ thấy tên đã che
        assertThat(res.getPatientName()).isEqualTo("Nguyễn V. Nam");
    }

    @Test
    void selfCheckIn_existingActiveTicket_doesNotRevealTicketNumberOrRoom() {
        stubRoomWithCurrentShift();
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        QueueTicket existing = QueueTicket.builder().id(1L).ticketNumber("P101-002")
                .examinationRoom(room).status("WAITING").build();
        when(queueTicketRepository.findPatientActiveTickets(any(), eq(10L), any()))
                .thenReturn(List.of(existing));

        assertThatThrownBy(() -> service.selfCheckIn(request("Nguyễn Văn Nam")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("đã có số thứ tự còn hiệu lực")
                .hasMessageNotContaining("P101-002")
                .hasMessageNotContaining("P.101");
        verify(queueTicketRepository, never()).save(any());
    }

    @Test
    void selfCheckIn_newPatientClaimingOldAge_getsNoAgePriority_andDobIsNotStoredInProfile() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25)));
        stubRoomWithCurrentShift();
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of());
        when(patientRepository.save(any(Patient.class))).thenAnswer(inv -> {
            Patient p = inv.getArgument(0);
            p.setId(11L);
            return p;
        });
        QueueTicket[] saved = stubSaveAndLookupTicket();

        CheckInRequest req = request("Trần Văn Lão");
        req.setPatientDob(LocalDate.of(1940, 1, 1));

        service.selfCheckIn(req);

        assertThat(saved[0].getPriorityScore()).isZero();
        assertThat(saved[0].getPatientDob()).isEqualTo(LocalDate.of(1940, 1, 1)); // vẫn ghi trên vé để lễ tân đối chiếu
        ArgumentCaptor<Patient> created = ArgumentCaptor.forClass(Patient.class);
        verify(patientRepository).save(created.capture());
        assertThat(created.getValue().getDateOfBirth()).isNull();
    }

    @Test
    void selfCheckIn_existingPatientWithElderlyDobInProfile_keepsAgePriority_evenIfFormSaysOtherwise() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25)));
        stubRoomWithCurrentShift();
        patient.setDateOfBirth(LocalDate.of(1940, 5, 5));
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        QueueTicket[] saved = stubSaveAndLookupTicket();

        CheckInRequest req = request("Nguyễn Văn Nam");
        req.setPatientDob(LocalDate.of(1995, 1, 1));

        service.selfCheckIn(req);

        assertThat(saved[0].getPriorityScore()).isEqualTo(30);
        assertThat(saved[0].getPatientDob()).isEqualTo(LocalDate.of(1940, 5, 5));
    }

    @Test
    void selfCheckIn_rejectsNonExamRoom() {
        ExaminationRoom lab = ExaminationRoom.builder().id(8L).roomNumber("XN.01").roomType("XET_NGHIEM").build();
        when(examinationRoomRepository.findByIdForUpdate(8L)).thenReturn(Optional.of(lab));

        CheckInRequest req = request("Nguyễn Văn Nam");
        req.setExaminationRoomId(8L);

        assertThatThrownBy(() -> service.selfCheckIn(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("không nhận lấy số khám trực tuyến");
        verify(queueTicketRepository, never()).save(any());
    }

    @Test
    void selfCheckIn_rejectsInvalidPhone() {
        CheckInRequest req = request("Nguyễn Văn Nam");
        req.setPatientPhone("12345");

        assertThatThrownBy(() -> service.selfCheckIn(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Số điện thoại không hợp lệ");
        verifyNoInteractions(examinationRoomRepository);
    }

    @Test
    void normalizeSelfCheckInPhone_acceptsCommonVietnameseFormats() {
        assertThat(QueueService.normalizeSelfCheckInPhone("+84 901 234 567")).isEqualTo("0901234567");
        assertThat(QueueService.normalizeSelfCheckInPhone("0901.234.567")).isEqualTo("0901234567");
        assertThat(QueueService.normalizeSelfCheckInPhone("84901234567")).isEqualTo("0901234567");
        assertThat(QueueService.normalizeSelfCheckInPhone("02438123456")).isEqualTo("02438123456");
    }

    @Test
    void selfCheckIn_rejectsWhenPhoneReachedDailyLimit() {
        when(examinationRoomRepository.findByIdForUpdate(room.getId())).thenReturn(Optional.of(room));
        when(queueTicketRepository.countByTicketDateAndPatientPhone(any(), eq("0901234567")))
                .thenReturn((long) QueueService.MAX_SELF_CHECK_INS_PER_PHONE_PER_DAY);

        assertThatThrownBy(() -> service.selfCheckIn(request("Nguyễn Bé Bi")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("liên hệ quầy tiếp đón");
        verify(queueTicketRepository, never()).save(any());
        verify(patientRepository, never()).save(any());
    }

    @Test
    void selfCheckIn_forSelf_usesAccountPatient_evenWhenTypedNameDiffers() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25)));
        stubRoomWithCurrentShift();
        Patient account = Patient.builder().id(20L).fullName("Nguyễn Thị Hoa").gender("Nữ")
                .dateOfBirth(LocalDate.of(1950, 2, 2)).emergencyContactPhone("0988 777 666").build();
        when(accessGuard.currentPatient()).thenReturn(Optional.of(account));
        QueueTicket[] saved = stubSaveAndLookupTicket();

        CheckInRequest req = request("Nguyen Thi Hoa"); // gõ thiếu dấu
        req.setForSelf(true);
        req.setPatientDob(LocalDate.of(2000, 1, 1));

        service.selfCheckIn(req);

        QueueTicket ticket = saved[0];
        assertThat(ticket.getPatient()).isSameAs(account);
        assertThat(ticket.getPatientName()).isEqualTo("Nguyễn Thị Hoa");
        assertThat(ticket.getPatientPhone()).isEqualTo("0988777666");
        assertThat(ticket.getPatientGender()).isEqualTo("Nữ");
        assertThat(ticket.getPatientDob()).isEqualTo(LocalDate.of(1950, 2, 2));
        assertThat(ticket.getPriorityScore()).isEqualTo(30); // tuổi theo hồ sơ tài khoản
        verify(patientRepository, never()).findByPhoneNumber(any());
        verify(patientRepository, never()).save(any());
    }

    @Test
    void selfCheckIn_forSelf_withoutPatientAccount_isRejected() {
        when(accessGuard.currentPatient()).thenReturn(Optional.empty());
        CheckInRequest req = request("Nguyễn Văn Nam");
        req.setForSelf(true);

        assertThatThrownBy(() -> service.selfCheckIn(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("đăng nhập");
        verify(queueTicketRepository, never()).save(any());
    }

    @Test
    void staffCheckIn_isNotLimitedByOnlineRules() {
        // Quầy tiếp đón vẫn nhận SĐT tự do và vẫn thấy số vé cũ trong thông báo trùng số (đã có test riêng)
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25)));
        stubRoomWithCurrentShift();
        when(patientRepository.findByPhoneNumber("113")).thenReturn(List.of());
        when(patientRepository.save(any(Patient.class))).thenAnswer(inv -> {
            Patient p = inv.getArgument(0);
            p.setId(12L);
            return p;
        });
        stubSaveTicket();

        CheckInRequest req = request("Khách Vãng Lai");
        req.setPatientPhone("113");
        req.setPatientDob(LocalDate.of(1940, 1, 1));

        QueueTicketResponse res = service.checkIn(req);

        assertThat(res.getPriorityScore()).isEqualTo(30);
        verify(queueTicketRepository, never()).countByTicketDateAndPatientPhone(any(), any());
    }

    @Test
    void staffCheckIn_appointmentOfAnotherPatient_isRejected() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25))); // ca giả lập kéo dài tới now + 90 phút
        stubRoomWithCurrentShift();
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        Patient someoneElse = Patient.builder().id(77L).fullName("Người Khác").build();
        when(appointmentRepository.findById(7L)).thenReturn(Optional.of(Appointment.builder()
                .id(7L).appointmentCode("LH-007").patient(someoneElse)
                .appointmentDate(LocalDate.now()).status("CONFIRMED").build()));

        CheckInRequest req = request("Nguyễn Văn Nam");
        req.setAppointmentId(7L);

        assertThatThrownBy(() -> service.checkIn(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("không hợp lệ");
        verify(queueTicketRepository, never()).save(any());
    }

    @Test
    void staffCheckIn_validAppointment_addsAppointmentPriority() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25))); // ca giả lập kéo dài tới now + 90 phút
        stubRoomWithCurrentShift();
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        when(appointmentRepository.findById(7L)).thenReturn(Optional.of(Appointment.builder()
                .id(7L).appointmentCode("LH-007").patient(patient)
                .appointmentDate(LocalDate.now()).status("CONFIRMED").build()));
        stubSaveTicket();

        CheckInRequest req = request("Nguyễn Văn Nam");
        req.setAppointmentId(7L);

        QueueTicketResponse res = service.checkIn(req);

        assertThat(res.getPriorityScore()).isEqualTo(20);
        // Lịch hẹn đã giữ chỗ lúc đặt, không chiếm thêm chỗ của ca
        verify(workScheduleService, never()).occupySlot(any());
    }

    // ===== Khách vãng lai chiếm chỗ của ca trực =====

    @Test
    void staffCheckIn_walkIn_occupiesSlotOfOnDutyShift() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25)));
        WorkSchedule current = shift(afternoonDoctor, now.minusMinutes(30), now.plusMinutes(90), "AVAILABLE");
        current.setId(60L);
        when(examinationRoomRepository.findByIdForUpdate(room.getId())).thenReturn(Optional.of(room));
        when(workScheduleService.findOnDutySchedule(eq(room.getId()), any(), any())).thenReturn(Optional.of(current));
        when(workScheduleService.occupySlot(60L)).thenReturn(current);
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        stubSaveTicket();

        service.checkIn(request("Nguyễn Văn Nam"));

        ArgumentCaptor<QueueTicket> captor = ArgumentCaptor.forClass(QueueTicket.class);
        verify(queueTicketRepository).save(captor.capture());
        assertThat(captor.getValue().getSlotSchedule()).isSameAs(current);
        verify(workScheduleService).occupySlot(60L);
    }

    @Test
    void selfCheckIn_withoutAppointment_alsoOccupiesSlot() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25)));
        WorkSchedule current = shift(afternoonDoctor, now.minusMinutes(30), now.plusMinutes(90), "AVAILABLE");
        current.setId(61L);
        when(examinationRoomRepository.findByIdForUpdate(room.getId())).thenReturn(Optional.of(room));
        when(workScheduleService.findOnDutySchedule(eq(room.getId()), any(), any())).thenReturn(Optional.of(current));
        when(workScheduleService.occupySlot(61L)).thenReturn(current);
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        QueueTicket[] saved = stubSaveAndLookupTicket();

        service.selfCheckIn(request("Nguyễn Văn Nam"));

        assertThat(saved[0].getSlotSchedule()).isSameAs(current);
    }

    // ===== Lấy số online cho bản thân khi có lịch hẹn hôm nay =====

    private Patient accountPatientWithoutDob() {
        return Patient.builder().id(20L).fullName("Nguyễn Thị Hoa").gender("Nữ")
                .emergencyContactPhone("0988777666").build();
    }

    private Appointment todayAppointment(Patient owner, ExaminationRoom apptRoom, Doctor doctor) {
        WorkSchedule ws = WorkSchedule.builder().id(70L).doctor(doctor).examinationRoom(apptRoom)
                .workDate(LocalDate.now()).status("AVAILABLE").build();
        return Appointment.builder().id(7L).appointmentCode("LH-007").patient(owner).doctor(doctor)
                .workSchedule(ws).appointmentDate(LocalDate.now()).status("CONFIRMED")
                .reasonForVisit("Tái khám huyết áp").build();
    }

    @Test
    void selfCheckIn_forSelf_withAppointmentInSameRoom_linksAppointment() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25)));
        stubRoomWithCurrentShift();
        Patient account = accountPatientWithoutDob();
        when(accessGuard.currentPatient()).thenReturn(Optional.of(account));
        Appointment appt = todayAppointment(account, room, morningDoctor);
        when(appointmentRepository.findByPatientIdAndAppointmentDateAndStatusIn(eq(20L), eq(LocalDate.now()), anyCollection()))
                .thenReturn(List.of(appt));
        QueueTicket[] saved = stubSaveAndLookupTicket();

        CheckInRequest req = request("Nguyễn Thị Hoa");
        req.setForSelf(true);
        service.selfCheckIn(req);

        QueueTicket ticket = saved[0];
        assertThat(ticket.getHasAppointment()).isTrue();
        assertThat(ticket.getPriorityScore()).isEqualTo(20);
        assertThat(ticket.getDoctor()).isEqualTo(morningDoctor); // bác sĩ của lịch hẹn, không phải ca hiện tại
        assertThat(ticket.getNotes()).isEqualTo("[Lịch hẹn LH-007] Tái khám huyết áp");
        assertThat(appt.getStatus()).isEqualTo("CHECKED_IN");
        assertThat(appt.getQueueTicket()).isSameAs(ticket);
        assertThat(appt.getConfirmedAt()).isNotNull();
        verify(appointmentRepository).save(appt);
        assertThat(ticket.getSlotSchedule()).isNull();
        verify(workScheduleService, never()).occupySlot(any());
    }

    @Test
    void selfCheckIn_forSelf_withAppointmentInAnotherRoom_isRejected() {
        when(examinationRoomRepository.findByIdForUpdate(room.getId())).thenReturn(Optional.of(room));
        Patient account = accountPatientWithoutDob();
        when(accessGuard.currentPatient()).thenReturn(Optional.of(account));
        ExaminationRoom otherRoom = ExaminationRoom.builder().id(4L).roomNumber("P.202").build();
        when(appointmentRepository.findByPatientIdAndAppointmentDateAndStatusIn(eq(20L), eq(LocalDate.now()), anyCollection()))
                .thenReturn(List.of(todayAppointment(account, otherRoom, morningDoctor)));

        CheckInRequest req = request("Nguyễn Thị Hoa");
        req.setForSelf(true);

        assertThatThrownBy(() -> service.selfCheckIn(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("LH-007")
                .hasMessageContaining("P.202");
        verify(queueTicketRepository, never()).save(any());
    }

    // ===== Không cho gắn vé vào hồ sơ đã có tài khoản của người khác =====

    @Test
    void selfCheckIn_forOthers_matchingRecordOwnedByAnotherAccount_isRejected() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25)));
        stubRoomWithCurrentShift();
        patient.setUser(User.builder().username("nam").email("nam@test.vn").build());
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        when(accessGuard.currentPatient()).thenReturn(Optional.empty()); // khách không đăng nhập

        assertThatThrownBy(() -> service.selfCheckIn(request("Nguyễn Văn Nam")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("đã có tài khoản");
        verify(queueTicketRepository, never()).save(any());
    }

    @Test
    void selfCheckIn_forOthers_matchingOwnRecord_isAllowed() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25)));
        stubRoomWithCurrentShift();
        patient.setUser(User.builder().username("nam").build());
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient));
        when(accessGuard.currentPatient()).thenReturn(Optional.of(patient));
        QueueTicket[] saved = stubSaveAndLookupTicket();

        service.selfCheckIn(request("Nguyễn Văn Nam"));

        assertThat(saved[0].getPatient()).isSameAs(patient);
    }

    @Test
    void selfCheckIn_forOthers_matchingRecordWithoutAccount_stillReusesRecord() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.getHour() >= 1 && now.isBefore(LocalTime.of(22, 25)));
        stubRoomWithCurrentShift();
        when(patientRepository.findByPhoneNumber("0901234567")).thenReturn(List.of(patient)); // hồ sơ vãng lai, chưa có tài khoản
        QueueTicket[] saved = stubSaveAndLookupTicket();

        service.selfCheckIn(request("Nguyễn Văn Nam"));

        assertThat(saved[0].getPatient()).isSameAs(patient);
        verify(accessGuard, never()).currentPatient();
    }
}

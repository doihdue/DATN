package com.demo.be.service;

import com.demo.be.dto.request.BatchWorkScheduleRequest;
import com.demo.be.dto.request.WorkScheduleRequest;
import com.demo.be.dto.response.BatchWorkScheduleResponse;
import com.demo.be.dto.response.WorkScheduleResponse;
import com.demo.be.exception.BadRequestException;
import com.demo.be.model.Appointment;
import com.demo.be.model.Doctor;
import com.demo.be.model.ExaminationRoom;
import com.demo.be.model.WorkSchedule;
import com.demo.be.repository.AppointmentRepository;
import com.demo.be.repository.DoctorRepository;
import com.demo.be.repository.ExaminationRoomRepository;
import com.demo.be.repository.UserRepository;
import com.demo.be.repository.WorkScheduleRepository;
import com.demo.be.service.WorkScheduleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.mockito.Spy;
import com.demo.be.dto.response.ShiftCoverageResponse;
import com.demo.be.schedule.WorkloadPolicy;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WorkScheduleServiceTest {

    @Mock private WorkScheduleRepository workScheduleRepository;
    @Mock private DoctorRepository doctorRepository;
    @Mock private ExaminationRoomRepository examinationRoomRepository;
    @Mock private AppointmentRepository appointmentRepository;
    @Mock private UserRepository userRepository;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock private jakarta.persistence.EntityManager entityManager;
    @Spy private WorkloadPolicy workloadPolicy = new WorkloadPolicy(48, 12, 12, 60);

    @InjectMocks
    private WorkScheduleService service;

    private Doctor doctor;
    private ExaminationRoom room;
    private LocalDate futureDate;

    @BeforeEach
    void setUp() {
        doctor = Doctor.builder().id(1L).fullName("BS.CKII Nguyễn Văn Hùng").build();
        room = ExaminationRoom.builder().id(10L).roomNumber("P.101").roomName("Phòng khám Nội 1").build();
        futureDate = LocalDate.now().plusDays(2);
    }

    private WorkScheduleRequest buildRequest(LocalDate date, LocalTime start, LocalTime end) {
        return WorkScheduleRequest.builder()
                .doctorId(doctor.getId())
                .examinationRoomId(room.getId())
                .workDate(date)
                .startTime(start)
                .endTime(end)
                .shiftType("CA_SÁNG")
                .maxPatients(30)
                .build();
    }

    @Test
    void createSchedule_success() {
        WorkScheduleRequest req = buildRequest(futureDate, LocalTime.of(8, 0), LocalTime.of(12, 0));

        when(doctorRepository.findById(doctor.getId())).thenReturn(Optional.of(doctor));
        when(examinationRoomRepository.findById(room.getId())).thenReturn(Optional.of(room));
        when(workScheduleRepository.hasDoctorConflict(eq(doctor.getId()), eq(futureDate), any(), any(), isNull()))
                .thenReturn(false);
        when(workScheduleRepository.hasRoomConflict(eq(room.getId()), eq(futureDate), any(), any(), isNull()))
                .thenReturn(false);
        when(workScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        WorkScheduleResponse res = service.createSchedule(req);

        assertThat(res).isNotNull();
        assertThat(res.getDoctorId()).isEqualTo(doctor.getId());
        assertThat(res.getExaminationRoomId()).isEqualTo(room.getId());
        assertThat(res.getWorkDate()).isEqualTo(futureDate);
        assertThat(res.getStatus()).isEqualTo("AVAILABLE");
        // Chọn ca Sáng thì giờ lấy theo khung chuẩn 07:00–12:00
        assertThat(res.getStartTime()).isEqualTo(LocalTime.of(7, 0));
        assertThat(res.getEndTime()).isEqualTo(LocalTime.of(12, 0));
        verify(workScheduleRepository).saveAll(anyList());
    }

    @Test
    void createSchedule_timesNotMatchingTemplate_throwsBadRequest() {
        WorkScheduleRequest req = buildRequest(futureDate, LocalTime.of(7, 30), LocalTime.of(12, 0));
        req.setShiftType(null);

        assertThatThrownBy(() -> service.createSchedule(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("không đúng khung ca chuẩn");
    }

    @Test
    void createSchedule_pastDate_throwsBadRequest() {
        LocalDate pastDate = LocalDate.now().minusDays(1);
        WorkScheduleRequest req = buildRequest(pastDate, LocalTime.of(8, 0), LocalTime.of(12, 0));

        assertThatThrownBy(() -> service.createSchedule(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Không thể xếp ca vào ngày đã qua");
    }

    @Test
    void createSchedule_doctorConflict_throwsBadRequest() {
        WorkScheduleRequest req = buildRequest(futureDate, LocalTime.of(8, 0), LocalTime.of(12, 0));

        when(doctorRepository.findById(doctor.getId())).thenReturn(Optional.of(doctor));
        when(examinationRoomRepository.findById(room.getId())).thenReturn(Optional.of(room));
        when(workScheduleRepository.hasDoctorConflict(eq(doctor.getId()), eq(futureDate), any(), any(), isNull()))
                .thenReturn(true);

        assertThatThrownBy(() -> service.createSchedule(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("đã có ca làm việc khác trùng hoặc giao nhau");
    }

    @Test
    void createSchedule_roomConflict_throwsBadRequest() {
        WorkScheduleRequest req = buildRequest(futureDate, LocalTime.of(8, 0), LocalTime.of(12, 0));

        when(doctorRepository.findById(doctor.getId())).thenReturn(Optional.of(doctor));
        when(examinationRoomRepository.findById(room.getId())).thenReturn(Optional.of(room));
        when(workScheduleRepository.hasDoctorConflict(eq(doctor.getId()), eq(futureDate), any(), any(), isNull()))
                .thenReturn(false);
        when(workScheduleRepository.hasRoomConflict(eq(room.getId()), eq(futureDate), any(), any(), isNull()))
                .thenReturn(true);

        assertThatThrownBy(() -> service.createSchedule(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("đã được xếp ca cho bác sĩ khác");
    }

    @Test
    void createBatchSchedules_successWithPartialConflict() {
        LocalDate date1 = LocalDate.now().plusDays(1);
        LocalDate date2 = LocalDate.now().plusDays(2);

        BatchWorkScheduleRequest batchReq = BatchWorkScheduleRequest.builder()
                .doctorId(doctor.getId())
                .examinationRoomId(room.getId())
                .workDates(List.of(date1, date2))
                .startTime(LocalTime.of(8, 0))
                .endTime(LocalTime.of(12, 0))
                .shiftType("CA_SÁNG")
                .maxPatients(25)
                .build();

        when(doctorRepository.findById(doctor.getId())).thenReturn(Optional.of(doctor));
        when(examinationRoomRepository.findById(room.getId())).thenReturn(Optional.of(room));

        // Date 1: Bác sĩ đã có lịch trùng
        WorkSchedule conflictSchedule = WorkSchedule.builder()
                .doctor(doctor)
                .workDate(date1)
                .startTime(LocalTime.of(8, 0))
                .endTime(LocalTime.of(12, 0))
                .status("AVAILABLE")
                .build();
        when(workScheduleRepository.findDoctorSchedules(eq(doctor.getId()), any(), any()))
                .thenReturn(List.of(conflictSchedule));
        when(workScheduleRepository.filterSchedules(any(), any(), isNull(), isNull(), eq(room.getId())))
                .thenReturn(Collections.emptyList());

        when(workScheduleRepository.saveAll(anyList())).thenAnswer(inv -> {
            List<WorkSchedule> list = inv.getArgument(0);
            return list;
        });

        BatchWorkScheduleResponse response = service.createBatchSchedules(batchReq);

        assertThat(response.getTotalRequested()).isEqualTo(2);
        assertThat(response.getSuccessCount()).isEqualTo(1); // date2 succeeds
        assertThat(response.getConflictCount()).isEqualTo(1); // date1 conflicts
        assertThat(response.getConflictMessages()).hasSize(1);
        assertThat(response.getConflictMessages().get(0)).contains("Bác sĩ " + doctor.getFullName());
    }

    @Test
    void cancelSchedule_success() {
        WorkSchedule schedule = WorkSchedule.builder()
                .id(200L)
                .doctor(doctor)
                .examinationRoom(room)
                .workDate(futureDate)
                .startTime(LocalTime.of(8, 0))
                .endTime(LocalTime.of(12, 0))
                .status("AVAILABLE")
                .currentBookedCount(2)
                .build();

        Appointment app1 = Appointment.builder().id(1L).status("CONFIRMED").build();
        Appointment app2 = Appointment.builder().id(2L).status("PENDING").build();

        when(workScheduleRepository.findByIdForUpdate(200L)).thenReturn(Optional.of(schedule));
        when(appointmentRepository.findByWorkScheduleIdAndStatusIn(eq(200L), anyList()))
                .thenReturn(List.of(app1, app2));
        when(workScheduleRepository.save(any(WorkSchedule.class))).thenAnswer(inv -> inv.getArgument(0));

        WorkScheduleResponse res = service.cancelSchedule(200L, "Bác sĩ bận công tác đột xuất");

        assertThat(res.getStatus()).isEqualTo("CANCELLED");
        assertThat(app1.getStatus()).isEqualTo("CANCELLED");
        assertThat(app2.getStatus()).isEqualTo("CANCELLED");
        verify(appointmentRepository).saveAll(anyList());
    }

    @Test
    void deleteSchedule_withBookedAppointments_throwsBadRequest() {
        WorkSchedule schedule = WorkSchedule.builder()
                .id(201L)
                .workDate(futureDate)
                .currentBookedCount(3)
                .build();

        when(workScheduleRepository.findById(201L)).thenReturn(Optional.of(schedule));

        assertThatThrownBy(() -> service.deleteSchedule(201L))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("đã có 3 bệnh nhân đặt lịch");
    }

    // ===== Khách vãng lai chiếm chỗ của ca =====

    private WorkSchedule shiftWith(long id, int booked, int max, String status) {
        WorkSchedule ws = WorkSchedule.builder().id(id).doctor(doctor).examinationRoom(room)
                .workDate(LocalDate.now()).startTime(LocalTime.of(8, 0)).endTime(LocalTime.of(12, 0))
                .maxPatients(max).currentBookedCount(booked).status(status).build();
        when(workScheduleRepository.findById(id)).thenReturn(Optional.of(ws));
        return ws;
    }

    @Test
    void occupySlot_lastSlot_marksShiftFull_andRefreshesWithLock() {
        WorkSchedule ws = shiftWith(300L, 29, 30, "AVAILABLE");
        when(workScheduleRepository.save(ws)).thenReturn(ws);

        service.occupySlot(300L);

        assertThat(ws.getCurrentBookedCount()).isEqualTo(30);
        assertThat(ws.getStatus()).isEqualTo("FULL");
        verify(entityManager).refresh(ws, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
    }

    @Test
    void occupySlot_shiftAlreadyFull_stillCountsWalkIn() {
        WorkSchedule ws = shiftWith(301L, 30, 30, "FULL");
        when(workScheduleRepository.save(ws)).thenReturn(ws);

        service.occupySlot(301L);

        assertThat(ws.getCurrentBookedCount()).isEqualTo(31);
        assertThat(ws.getStatus()).isEqualTo("FULL");
    }

    @Test
    void releaseSlot_belowMax_reopensShift() {
        WorkSchedule ws = shiftWith(302L, 30, 30, "FULL");

        service.releaseSlot(302L);

        assertThat(ws.getCurrentBookedCount()).isEqualTo(29);
        assertThat(ws.getStatus()).isEqualTo("AVAILABLE");
    }

    @Test
    void moveSlot_movesOneSlotBetweenShifts() {
        WorkSchedule from = shiftWith(303L, 5, 30, "AVAILABLE");
        WorkSchedule to = shiftWith(304L, 29, 30, "AVAILABLE");
        when(workScheduleRepository.save(any(WorkSchedule.class))).thenAnswer(inv -> inv.getArgument(0));

        WorkSchedule result = service.moveSlot(303L, 304L);

        assertThat(result).isSameAs(to);
        assertThat(from.getCurrentBookedCount()).isEqualTo(4);
        assertThat(to.getCurrentBookedCount()).isEqualTo(30);
        assertThat(to.getStatus()).isEqualTo("FULL");
    }

    // ===== Khung ca khép kín, giới hạn giờ, độ phủ 24/24 =====

    private WorkSchedule existing(long id, Doctor doc, LocalDate date, LocalTime start, LocalTime end) {
        return WorkSchedule.builder().id(id).doctor(doc).examinationRoom(room).workDate(date)
                .startTime(start).endTime(end).maxPatients(20).currentBookedCount(0).status("AVAILABLE").build();
    }

    private void stubDoctorAndRoom() {
        when(doctorRepository.findById(doctor.getId())).thenReturn(Optional.of(doctor));
        when(examinationRoomRepository.findById(room.getId())).thenReturn(Optional.of(room));
        when(workScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void createNightShift_savesTwoSegmentsAcrossMidnight() {
        stubDoctorAndRoom();
        WorkScheduleRequest req = buildRequest(futureDate, LocalTime.of(22, 0), LocalTime.of(7, 0));
        req.setShiftType("CA_ĐÊM");

        service.createSchedule(req);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<WorkSchedule>> captor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(workScheduleRepository).saveAll(captor.capture());
        List<WorkSchedule> saved = captor.getValue();
        assertThat(saved).hasSize(2);
        assertThat(saved.get(0).getWorkDate()).isEqualTo(futureDate);
        assertThat(saved.get(0).getStartTime()).isEqualTo(LocalTime.of(22, 0));
        assertThat(saved.get(0).getEndTime()).isEqualTo(LocalTime.of(23, 59, 59));
        assertThat(saved.get(1).getWorkDate()).isEqualTo(futureDate.plusDays(1));
        assertThat(saved.get(1).getStartTime()).isEqualTo(LocalTime.MIDNIGHT);
        assertThat(saved.get(1).getEndTime()).isEqualTo(LocalTime.of(7, 0));
        assertThat(saved).allMatch(ws -> "CA_ĐÊM".equals(ws.getShiftType()));
    }

    @Test
    void createSchedule_overWeeklyLimit_throwsBadRequest() {
        stubDoctorAndRoom();
        // Tuần sau: đã có 4 ngày Sáng + Chiều = 40 giờ, thêm 1 ngày Sáng + Chiều thành 50 giờ
        LocalDate monday = WorkloadPolicy.weekStart(LocalDate.now()).plusWeeks(1);
        List<WorkSchedule> week = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            week.add(existing(10 + i, doctor, monday.plusDays(i), LocalTime.of(7, 0), LocalTime.of(17, 0)));
        }
        week.add(existing(20, doctor, monday.plusDays(4), LocalTime.of(7, 0), LocalTime.of(12, 0)));
        when(workScheduleRepository.findDoctorSchedules(eq(doctor.getId()), any(), any())).thenReturn(week);

        WorkScheduleRequest req = buildRequest(monday.plusDays(4), LocalTime.of(12, 0), LocalTime.of(17, 0));
        req.setShiftType("CA_CHIỀU");

        assertThatThrownBy(() -> service.createSchedule(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("tối đa 48 giờ/tuần");
        verify(workScheduleRepository, never()).saveAll(anyList());
    }

    @Test
    void createSchedule_morningAfterNight_throwsBadRequest() {
        stubDoctorAndRoom();
        // Đêm hôm trước (22:00–07:00) rồi khám Sáng luôn: làm liên tục 14 giờ
        when(workScheduleRepository.findDoctorSchedules(eq(doctor.getId()), any(), any())).thenReturn(List.of(
                existing(30, doctor, futureDate.minusDays(1), LocalTime.of(22, 0), LocalTime.of(23, 59, 59)),
                existing(31, doctor, futureDate, LocalTime.MIDNIGHT, LocalTime.of(7, 0))));

        WorkScheduleRequest req = buildRequest(futureDate, LocalTime.of(7, 0), LocalTime.of(12, 0));

        assertThatThrownBy(() -> service.createSchedule(req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("làm liên tục 14 giờ");
    }

    @Test
    void cancelSchedule_lastDoctorOfShift_isBlocked() {
        WorkSchedule morning = existing(400, doctor, futureDate, LocalTime.of(7, 0), LocalTime.of(12, 0));
        when(workScheduleRepository.findByIdForUpdate(400L)).thenReturn(Optional.of(morning));
        when(workScheduleRepository.filterSchedules(any(), any(), isNull(), isNull(), isNull())).thenReturn(List.of(morning));

        assertThatThrownBy(() -> service.cancelSchedule(400L, "Bác sĩ nghỉ ốm"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("sẽ không còn bác sĩ nào trực");
        assertThat(morning.getStatus()).isEqualTo("AVAILABLE");
    }

    @Test
    void cancelSchedule_anotherDoctorStillCovers_isAllowed() {
        Doctor other = Doctor.builder().id(2L).fullName("BS. Trần Thị Hoa").build();
        WorkSchedule morning = existing(401, doctor, futureDate, LocalTime.of(7, 0), LocalTime.of(12, 0));
        WorkSchedule otherMorning = existing(402, other, futureDate, LocalTime.of(7, 0), LocalTime.of(12, 0));
        when(workScheduleRepository.findByIdForUpdate(401L)).thenReturn(Optional.of(morning));
        when(workScheduleRepository.filterSchedules(any(), any(), isNull(), isNull(), isNull()))
                .thenReturn(List.of(morning, otherMorning));
        when(workScheduleRepository.save(any(WorkSchedule.class))).thenAnswer(inv -> inv.getArgument(0));

        WorkScheduleResponse res = service.cancelSchedule(401L, "Bác sĩ nghỉ ốm");

        assertThat(res.getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void cancelNightSegment_alsoCancelsOtherHalf() {
        Doctor other = Doctor.builder().id(2L).fullName("BS. Trần Thị Hoa").build();
        WorkSchedule first = existing(500, doctor, futureDate, LocalTime.of(22, 0), LocalTime.of(23, 59, 59));
        first.setShiftType("CA_ĐÊM");
        WorkSchedule second = existing(501, doctor, futureDate.plusDays(1), LocalTime.MIDNIGHT, LocalTime.of(7, 0));
        second.setShiftType("CA_ĐÊM");
        // Bác sĩ khác cũng trực đêm đó nên huỷ không làm trống ca
        WorkSchedule otherFirst = existing(502, other, futureDate, LocalTime.of(22, 0), LocalTime.of(23, 59, 59));
        WorkSchedule otherSecond = existing(503, other, futureDate.plusDays(1), LocalTime.MIDNIGHT, LocalTime.of(7, 0));
        when(workScheduleRepository.findByIdForUpdate(500L)).thenReturn(Optional.of(first));
        when(workScheduleRepository.findByIdForUpdate(501L)).thenReturn(Optional.of(second));
        when(workScheduleRepository.findDoctorSchedules(doctor.getId(), futureDate.plusDays(1), futureDate.plusDays(1)))
                .thenReturn(List.of(second));
        when(workScheduleRepository.filterSchedules(any(), any(), isNull(), isNull(), isNull()))
                .thenReturn(List.of(first, second, otherFirst, otherSecond));
        when(workScheduleRepository.save(any(WorkSchedule.class))).thenAnswer(inv -> inv.getArgument(0));

        service.cancelSchedule(500L, "Đổi lịch");

        assertThat(first.getStatus()).isEqualTo("CANCELLED");
        assertThat(second.getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void getCoverage_reportsGapsPerShift() {
        WorkSchedule morning = existing(600, doctor, futureDate, LocalTime.of(7, 30), LocalTime.of(12, 0));
        WorkSchedule afternoon = existing(601, doctor, futureDate, LocalTime.of(12, 0), LocalTime.of(17, 0));
        when(workScheduleRepository.filterSchedules(futureDate, futureDate.plusDays(1), null, null, null))
                .thenReturn(List.of(morning, afternoon));

        List<ShiftCoverageResponse> coverage = service.getCoverage(futureDate, futureDate);

        assertThat(coverage).hasSize(4);
        ShiftCoverageResponse sang = coverage.get(0);
        assertThat(sang.getShiftType()).isEqualTo("CA_SÁNG");
        assertThat(sang.getCovered()).isFalse();
        assertThat(sang.getGaps()).containsExactly("07:00–07:30");
        assertThat(coverage.get(1).getCovered()).isTrue();
        assertThat(coverage.get(1).getDoctorNames()).containsExactly(doctor.getFullName());
        assertThat(coverage.get(2).getCovered()).isFalse();
        assertThat(coverage.get(3).getShiftType()).isEqualTo("CA_ĐÊM");
        assertThat(coverage.get(3).getCovered()).isFalse();
    }

    @Test
    void updateSchedule_changeDoctor_checksNewDoctorWorkload() {
        Doctor other = Doctor.builder().id(2L).fullName("BS. Trần Thị Hoa").build();
        WorkSchedule morning = existing(700, doctor, futureDate, LocalTime.of(7, 0), LocalTime.of(12, 0));
        morning.setShiftType("CA_SÁNG");
        when(workScheduleRepository.findByIdForUpdate(700L)).thenReturn(Optional.of(morning));
        when(doctorRepository.findById(2L)).thenReturn(Optional.of(other));
        when(examinationRoomRepository.findById(room.getId())).thenReturn(Optional.of(room));
        // Bác sĩ thay thế vừa trực đêm xong lúc 07:00 sáng nay
        when(workScheduleRepository.findDoctorSchedules(eq(2L), any(), any())).thenReturn(List.of(
                existing(701, other, futureDate.minusDays(1), LocalTime.of(22, 0), LocalTime.of(23, 59, 59)),
                existing(702, other, futureDate, LocalTime.MIDNIGHT, LocalTime.of(7, 0))));

        WorkScheduleRequest req = buildRequest(futureDate, LocalTime.of(7, 0), LocalTime.of(12, 0));
        req.setDoctorId(2L);
        req.setMaxPatients(20);

        assertThatThrownBy(() -> service.updateSchedule(700L, req))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("làm liên tục");
        assertThat(morning.getDoctor()).isSameAs(doctor);
    }

    @Test
    void getBookableSchedules_excludesNightShift() {
        WorkSchedule evening = existing(800, doctor, futureDate, LocalTime.of(17, 0), LocalTime.of(22, 0));
        WorkSchedule night = existing(801, doctor, futureDate, LocalTime.of(22, 0), LocalTime.of(23, 59, 59));
        night.setShiftType("CA_ĐÊM");
        when(workScheduleRepository.findBookableSchedules(any(), any(), any(), any())).thenReturn(List.of(evening, night));

        List<WorkScheduleResponse> res = service.getBookableSchedules(futureDate, futureDate, null, null);

        assertThat(res).extracting(WorkScheduleResponse::getId).containsExactly(800L);
    }
}

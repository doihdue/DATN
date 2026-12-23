package com.demo.be.service;

import com.demo.be.dto.request.BatchWorkScheduleRequest;
import com.demo.be.dto.request.WorkScheduleRequest;
import com.demo.be.dto.response.BatchWorkScheduleResponse;
import com.demo.be.dto.response.DoctorWorkloadResponse;
import com.demo.be.dto.response.ShiftCoverageResponse;
import com.demo.be.dto.response.ExaminationRoomResponse;
import com.demo.be.dto.response.WorkScheduleResponse;
import com.demo.be.email.event.AppointmentCancelledEvent;
import com.demo.be.exception.BadRequestException;
import com.demo.be.exception.ResourceNotFoundException;
import com.demo.be.model.Appointment;
import com.demo.be.model.Doctor;
import com.demo.be.model.ExaminationRoom;
import com.demo.be.model.User;
import com.demo.be.model.WorkSchedule;
import com.demo.be.repository.AppointmentRepository;
import com.demo.be.repository.DoctorRepository;
import com.demo.be.repository.ExaminationRoomRepository;
import com.demo.be.repository.UserRepository;
import com.demo.be.repository.WorkScheduleRepository;
import com.demo.be.schedule.CoverageCalculator;
import com.demo.be.schedule.ShiftTemplate;
import com.demo.be.schedule.TimeSlot;
import com.demo.be.schedule.WorkloadPolicy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class WorkScheduleService {

    private final WorkScheduleRepository workScheduleRepository;
    private final DoctorRepository doctorRepository;
    private final ExaminationRoomRepository examinationRoomRepository;
    private final AppointmentRepository appointmentRepository;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final EntityManager entityManager;
    private final WorkloadPolicy workloadPolicy;

    @Transactional(readOnly = true)
    public List<WorkScheduleResponse> getSchedules(
            LocalDate startDate,
            LocalDate endDate,
            Long doctorId,
            Long specialtyId,
            Long roomId
    ) {
        return workScheduleRepository.filterSchedules(startDate, endDate, doctorId, specialtyId, roomId)
                .stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<WorkScheduleResponse> getMySchedules(LocalDate startDate, LocalDate endDate) {
        // Bác sĩ xác định từ tài khoản đăng nhập, không nhận doctorId từ client
        Doctor doctor = getCurrentDoctor();
        return getSchedules(startDate, endDate, doctor.getId(), null, null);
    }

    @Transactional(readOnly = true)
    public List<WorkScheduleResponse> getBookableSchedules(
            LocalDate startDate,
            LocalDate endDate,
            Long doctorId,
            Long specialtyId
    ) {
        LocalDate today = LocalDate.now();
        LocalTime now = LocalTime.now();
        return workScheduleRepository.findBookableSchedules(startDate, endDate, doctorId, specialtyId)
                .stream()
                // Bỏ các ca hôm nay đã kết thúc
                .filter(ws -> !ws.getWorkDate().equals(today) || ws.getEndTime().isAfter(now))
                // Ca Đêm chỉ trực (lấy số tại quầy, cấp cứu), không mở đặt lịch online
                .filter(ws -> !isNight(ws))
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public WorkScheduleResponse createSchedule(WorkScheduleRequest request) {
        ShiftTemplate template = resolveTemplate(request.getShiftType(), request.getStartTime(), request.getEndTime());
        validateNotPastDate(request.getWorkDate());

        Doctor doctor = doctorRepository.findById(request.getDoctorId())
                .orElseThrow(() -> new ResourceNotFoundException("Bác sĩ", "id", request.getDoctorId()));

        ExaminationRoom room = findExamRoom(request.getExaminationRoomId());

        // Ca Đêm qua nửa đêm: 2 bản ghi (22:00–24:00 ngày D và 00:00–07:00 ngày D+1)
        List<ShiftTemplate.Segment> segments = template.segments(request.getWorkDate());
        for (ShiftTemplate.Segment segment : segments) {
            assertNoConflict(doctor, room, segment, null);
        }
        // Giới hạn giờ làm: 48 giờ/tuần, liên tục tối đa 12 giờ, nghỉ ít nhất 12 giờ
        assertWorkload(doctor, segments.stream().map(TimeSlot::of).toList(), Set.of());

        List<WorkSchedule> toSave = segments.stream()
                .map(segment -> buildSchedule(doctor, room, template, segment, request.getMaxPatients()))
                .toList();
        List<WorkSchedule> saved = workScheduleRepository.saveAll(toSave);
        log.info("-> Đã tạo ca {} mới: Bác sĩ {} tại phòng {} ngày {}",
                template.label(), doctor.getFullName(), room.getRoomNumber(), request.getWorkDate());
        return mapToResponse(saved.get(0));
    }

    @Transactional
    public BatchWorkScheduleResponse createBatchSchedules(BatchWorkScheduleRequest request) {
        // Các ngày Admin tick trên lịch tháng của bác sĩ (bỏ trùng, sắp tăng dần)
        List<LocalDate> workDates = request.getWorkDates().stream().distinct().sorted().toList();
        LocalDate firstDate = workDates.get(0);
        LocalDate lastDate = workDates.get(workDates.size() - 1);
        validateNotPastDate(firstDate);
        if (ChronoUnit.DAYS.between(firstDate, lastDate) > 180) {
            throw new BadRequestException("Chỉ xếp được lịch trong khoảng tối đa 180 ngày (khoảng 6 tháng)");
        }
        ShiftTemplate template = resolveTemplate(request.getShiftType(), request.getStartTime(), request.getEndTime());

        Doctor doctor = doctorRepository.findById(request.getDoctorId())
                .orElseThrow(() -> new ResourceNotFoundException("Bác sĩ", "id", request.getDoctorId()));

        ExaminationRoom room = findExamRoom(request.getExaminationRoomId());

        // Tải trước các ca của bác sĩ (trọn các tuần liên quan, để tính giờ/tuần) và của phòng trong cả khoảng ngày,
        // thay vì mỗi ngày lại truy vấn kiểm tra trùng
        List<WorkSchedule> doctorSchedules = new ArrayList<>(workScheduleRepository
                .findDoctorSchedules(doctor.getId(), WorkloadPolicy.loadFrom(firstDate), WorkloadPolicy.loadTo(lastDate))
                .stream().filter(ws -> !"CANCELLED".equals(ws.getStatus())).toList());
        List<WorkSchedule> roomSchedules = new ArrayList<>(workScheduleRepository
                .filterSchedules(firstDate, lastDate.plusDays(1), null, null, room.getId()));
        List<TimeSlot> doctorSlots = new ArrayList<>(doctorSchedules.stream().map(TimeSlot::of).toList());

        List<WorkSchedule> newSchedules = new ArrayList<>();
        List<String> conflictMessages = new ArrayList<>();
        int acceptedDays = 0;

        for (LocalDate date : workDates) {
            List<ShiftTemplate.Segment> segments = template.segments(date);

            // 1. Kiểm tra xung đột lịch Bác sĩ (kể cả các ca vừa thêm trong lần xếp này)
            if (segments.stream().anyMatch(s -> hasOverlap(doctorSchedules, s.date(), s.start(), s.end()))) {
                conflictMessages.add("Ngày " + date + ": Bác sĩ " + doctor.getFullName() +
                        " đã có ca làm việc khác trùng với ca " + template.label());
                continue;
            }

            // 2. Kiểm tra xung đột Phòng khám
            if (segments.stream().anyMatch(s -> hasOverlap(roomSchedules, s.date(), s.start(), s.end()))) {
                conflictMessages.add("Ngày " + date + ": Phòng " + room.getRoomNumber() + " (" + room.getRoomName() + ")" +
                        " đã được xếp ca cho bác sĩ khác trong ca " + template.label());
                continue;
            }

            // 3. Giới hạn giờ làm, cộng dồn cả các ngày đã nhận trong lần xếp này
            List<TimeSlot> slots = segments.stream().map(TimeSlot::of).toList();
            Optional<String> violation = workloadPolicy.findViolation(doctor.getFullName(), doctorSlots, slots);
            if (violation.isPresent()) {
                conflictMessages.add("Ngày " + date + ": " + violation.get());
                continue;
            }

            // Hợp lệ -> nhận ca (lưu một lần ở cuối)
            for (ShiftTemplate.Segment segment : segments) {
                WorkSchedule ws = buildSchedule(doctor, room, template, segment, request.getMaxPatients());
                newSchedules.add(ws);
                doctorSchedules.add(ws);
                roomSchedules.add(ws);
            }
            doctorSlots.addAll(slots);
            acceptedDays++;
        }
        int totalRequested = workDates.size();

        List<WorkScheduleResponse> createdSchedules = workScheduleRepository.saveAll(newSchedules).stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());

        log.info("-> Xếp ca {} nhiều ngày hoàn tất: Bác sĩ {} tại phòng {}, tổng ngày: {}, tạo thành công: {}, bị từ chối: {}",
                template.label(), doctor.getFullName(), room.getRoomNumber(), totalRequested, acceptedDays, conflictMessages.size());

        return BatchWorkScheduleResponse.builder()
                .totalRequested(totalRequested)
                .successCount(acceptedDays)
                .conflictCount(conflictMessages.size())
                .createdSchedules(createdSchedules)
                .conflictMessages(conflictMessages)
                .build();
    }

    @Transactional
    public WorkScheduleResponse updateSchedule(Long id, WorkScheduleRequest request) {
        WorkSchedule schedule = workScheduleRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Lịch làm việc", "id", id));
        if ("CANCELLED".equals(schedule.getStatus())) {
            throw new BadRequestException("Ca làm việc đã bị huỷ, không thể sửa");
        }
        if (schedule.getWorkDate().isBefore(LocalDate.now())) {
            throw new BadRequestException("Không thể sửa ca làm việc đã diễn ra (ngày " + schedule.getWorkDate() + ")");
        }
        validateNotPastDate(request.getWorkDate());

        Doctor doctor = doctorRepository.findById(request.getDoctorId())
                .orElseThrow(() -> new ResourceNotFoundException("Bác sĩ", "id", request.getDoctorId()));
        ExaminationRoom room = findExamRoom(request.getExaminationRoomId());

        boolean night = isNight(schedule);
        Optional<WorkSchedule> pair = night ? findNightPair(schedule) : Optional.empty();
        boolean timeChanged = !schedule.getWorkDate().equals(request.getWorkDate())
                || !schedule.getStartTime().equals(request.getStartTime())
                || !schedule.getEndTime().equals(request.getEndTime());

        // Các bản ghi sau khi sửa (ca Đêm gồm cả nửa còn lại)
        ShiftTemplate newTemplate = null;
        ShiftTemplate.Segment ownSegment;
        if (night) {
            if (timeChanged) {
                throw new BadRequestException("Ca Đêm chỉ đổi được bác sĩ, phòng khám hoặc số bệnh nhân tối đa. "
                        + "Muốn đổi ngày, hãy huỷ ca Đêm rồi xếp lại.");
            }
            ownSegment = new ShiftTemplate.Segment(schedule.getWorkDate(), schedule.getStartTime(), schedule.getEndTime());
        } else if (timeChanged) {
            newTemplate = resolveTemplate(request.getShiftType(), request.getStartTime(), request.getEndTime());
            if (newTemplate.overnight()) {
                throw new BadRequestException("Không đổi ca ngày thành ca Đêm được. Hãy huỷ ca này rồi xếp ca Đêm mới.");
            }
            ownSegment = newTemplate.segments(request.getWorkDate()).get(0);
        } else {
            ownSegment = new ShiftTemplate.Segment(schedule.getWorkDate(), schedule.getStartTime(), schedule.getEndTime());
        }

        // Bệnh nhân đã đặt theo ngày giờ của ca: có lịch hẹn thì không cho đổi ngày/giờ, không giảm dưới số đã đặt
        int booked = schedule.getCurrentBookedCount() != null ? schedule.getCurrentBookedCount() : 0;
        if (booked > 0 && timeChanged) {
            throw new BadRequestException("Ca làm việc đã có " + booked + " bệnh nhân (đặt lịch hoặc lấy số tại quầy) nên không thể đổi ngày/giờ. "
                    + "Chỉ có thể đổi bác sĩ, phòng khám hoặc số bệnh nhân tối đa.");
        }
        if (request.getMaxPatients() < booked) {
            throw new BadRequestException("Số bệnh nhân tối đa không được nhỏ hơn số bệnh nhân đã đặt lịch / lấy số (" + booked + ")");
        }

        // Kiểm tra trùng lịch, bỏ qua chính ca đang sửa
        assertNoConflict(doctor, room, ownSegment, id);
        pair.ifPresent(p -> assertNoConflict(doctor, room,
                new ShiftTemplate.Segment(p.getWorkDate(), p.getStartTime(), p.getEndTime()), p.getId()));

        List<WorkSchedule> group = new ArrayList<>();
        group.add(schedule);
        pair.ifPresent(group::add);
        Set<Long> groupIds = group.stream().map(WorkSchedule::getId).collect(Collectors.toSet());

        boolean doctorChanged = !schedule.getDoctor().getId().equals(doctor.getId());
        if (doctorChanged || timeChanged) {
            List<TimeSlot> newSlots = new ArrayList<>();
            newSlots.add(TimeSlot.of(ownSegment));
            pair.ifPresent(p -> newSlots.add(TimeSlot.of(p)));
            assertWorkload(doctor, newSlots, groupIds);
        }
        // Dời giờ/ngày không được làm một ca đang có người trực thành trống
        if (timeChanged) {
            assertCoverageKept(group, List.of(TimeSlot.of(ownSegment)));
        }

        // Đổi bác sĩ: lịch hẹn còn hiệu lực chuyển sang bác sĩ mới thay vì bị huỷ
        if (doctorChanged) {
            for (WorkSchedule ws : group) {
                List<Appointment> activeAppointments = appointmentRepository
                        .findByWorkScheduleIdAndStatusIn(ws.getId(), List.of("PENDING", "CONFIRMED"));
                activeAppointments.forEach(appointment -> appointment.setDoctor(doctor));
                appointmentRepository.saveAll(activeAppointments);
            }
        }

        schedule.setDoctor(doctor);
        schedule.setExaminationRoom(room);
        schedule.setWorkDate(ownSegment.date());
        if (newTemplate != null) {
            schedule.setShiftType(newTemplate.code());
        }
        schedule.setStartTime(ownSegment.start());
        schedule.setEndTime(ownSegment.end());
        schedule.setMaxPatients(request.getMaxPatients());
        schedule.setStatus(booked >= request.getMaxPatients() ? "FULL" : "AVAILABLE");

        pair.ifPresent(p -> {
            int pairBooked = p.getCurrentBookedCount() != null ? p.getCurrentBookedCount() : 0;
            p.setDoctor(doctor);
            p.setExaminationRoom(room);
            p.setMaxPatients(Math.max(request.getMaxPatients(), pairBooked));
            p.setStatus(pairBooked >= p.getMaxPatients() ? "FULL" : "AVAILABLE");
            workScheduleRepository.save(p);
        });

        WorkSchedule updated = workScheduleRepository.save(schedule);
        log.info("-> Đã cập nhật ca làm việc ID {}: Bác sĩ {} tại phòng {} ngày {}",
                id, doctor.getFullName(), room.getRoomNumber(), updated.getWorkDate());
        return mapToResponse(updated);
    }

    @Transactional
    public WorkScheduleResponse cancelSchedule(Long id, String reason) {
        WorkSchedule schedule = workScheduleRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Lịch làm việc", "id", id));
        if (schedule.getWorkDate().isBefore(LocalDate.now())) {
            throw new BadRequestException("Không thể hủy ca làm việc đã diễn ra (ngày " + schedule.getWorkDate() + ")");
        }

        // Ca Đêm: huỷ cả hai nửa (nửa đã qua ngày thì giữ nguyên làm lịch sử)
        List<WorkSchedule> group = new ArrayList<>();
        group.add(schedule);
        findNightPair(schedule)
                .filter(p -> !p.getWorkDate().isBefore(LocalDate.now()))
                .flatMap(p -> workScheduleRepository.findByIdForUpdate(p.getId()))
                .ifPresent(group::add);

        // Không cho huỷ nếu ca đó sẽ không còn bác sĩ nào trực
        assertCoverageKept(group, List.of());

        for (WorkSchedule ws : group) {
            cancelOne(ws, reason);
        }
        log.info("-> Đã hủy ca làm việc ID {}. Lý do: {}", id, reason);
        return mapToResponse(schedule);
    }

    private void cancelOne(WorkSchedule schedule, String reason) {
        schedule.setStatus("CANCELLED");

        // Huỷ theo các lịch hẹn online còn hiệu lực của ca này
        List<Appointment> activeAppointments = appointmentRepository
                .findByWorkScheduleIdAndStatusIn(schedule.getId(), List.of("PENDING", "CONFIRMED"));
        for (Appointment appointment : activeAppointments) {
            appointment.setStatus("CANCELLED");
            appointment.setCancellationReason("Ca khám bị huỷ: " + reason);
            try {
                eventPublisher.publishEvent(new AppointmentCancelledEvent(appointment, appointment.getCancellationReason()));
            } catch (Exception e) {
                log.warn("Lỗi khi bắn sự kiện gửi mail hủy lịch cho lịch hẹn ID {}: {}", appointment.getId(), e.getMessage());
            }
        }
        appointmentRepository.saveAll(activeAppointments);
        schedule.setCurrentBookedCount(Math.max(0,
                (schedule.getCurrentBookedCount() != null ? schedule.getCurrentBookedCount() : 0) - activeAppointments.size()));
        workScheduleRepository.save(schedule);
    }

    @Transactional
    public void deleteSchedule(Long id) {
        WorkSchedule schedule = workScheduleRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Lịch làm việc", "id", id));
        if (schedule.getWorkDate().isBefore(LocalDate.now())) {
            throw new BadRequestException("Không thể xóa ca làm việc đã diễn ra (ngày " + schedule.getWorkDate() + "), cần giữ lại để tra cứu lịch sử");
        }

        List<WorkSchedule> group = new ArrayList<>();
        group.add(schedule);
        findNightPair(schedule)
                .filter(p -> !p.getWorkDate().isBefore(LocalDate.now()))
                .ifPresent(group::add);

        for (WorkSchedule ws : group) {
            int booked = ws.getCurrentBookedCount() != null ? ws.getCurrentBookedCount() : 0;
            if (booked > 0) {
                throw new BadRequestException("Không thể xóa ca làm việc vì đã có " +
                        booked + " bệnh nhân đặt lịch hoặc lấy số. Hãy chọn Hủy ca!");
            }
        }
        assertCoverageKept(group, List.of());

        workScheduleRepository.deleteAll(group);
        log.info("-> Đã xóa hoàn toàn ca làm việc ID {}", id);
    }

    // =========================================================================
    // Độ phủ ca trực 24/24 và số giờ làm trong tuần
    // =========================================================================

    /** Độ phủ từng ca (Sáng, Chiều, Tối, Đêm) của từng ngày trên toàn phòng khám. */
    @Transactional(readOnly = true)
    public List<ShiftCoverageResponse> getCoverage(LocalDate startDate, LocalDate endDate) {
        if (endDate.isBefore(startDate)) {
            throw new BadRequestException("Ngày kết thúc phải sau ngày bắt đầu");
        }
        if (ChronoUnit.DAYS.between(startDate, endDate) > 62) {
            throw new BadRequestException("Chỉ xem độ phủ tối đa khoảng 2 tháng một lần");
        }
        List<WorkSchedule> active = workScheduleRepository.filterSchedules(startDate, endDate.plusDays(1), null, null, null)
                .stream().filter(this::countsForCoverage).toList();

        List<ShiftCoverageResponse> result = new ArrayList<>();
        for (LocalDate d = startDate; !d.isAfter(endDate); d = d.plusDays(1)) {
            for (ShiftTemplate template : ShiftTemplate.values()) {
                LocalDateTime from = template.startAt(d);
                LocalDateTime to = template.endAt(d);
                List<WorkSchedule> inShift = active.stream().filter(ws -> TimeSlot.of(ws).overlaps(from, to)).toList();
                List<TimeSlot> gaps = CoverageCalculator.gaps(inShift.stream().map(TimeSlot::of).toList(), from, to);
                result.add(ShiftCoverageResponse.builder()
                        .date(d)
                        .shiftType(template.code())
                        .shiftLabel(template.label())
                        .startTime(template.start())
                        .endTime(template.end())
                        .covered(gaps.isEmpty())
                        .doctorNames(inShift.stream().map(ws -> ws.getDoctor().getFullName()).distinct().toList())
                        .gaps(gaps.stream().map(WorkScheduleService::formatRange).toList())
                        .build());
            }
        }
        return result;
    }

    /** Số giờ đã xếp của mọi bác sĩ trong tuần chứa ngày {@code date}. */
    @Transactional(readOnly = true)
    public List<DoctorWorkloadResponse> getWeeklyWorkload(LocalDate date) {
        LocalDate monday = WorkloadPolicy.weekStart(date);
        LocalDate sunday = monday.plusDays(6);
        Map<Long, List<TimeSlot>> slotsByDoctor = workScheduleRepository.filterSchedules(monday, sunday, null, null, null)
                .stream()
                .filter(ws -> !"CANCELLED".equals(ws.getStatus()) && ws.getDoctor() != null)
                .collect(Collectors.groupingBy(ws -> ws.getDoctor().getId(),
                        Collectors.mapping(TimeSlot::of, Collectors.toList())));

        return doctorRepository.findAll().stream()
                .sorted(Comparator.comparing(Doctor::getFullName, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(doc -> DoctorWorkloadResponse.builder()
                        .doctorId(doc.getId())
                        .doctorName(doc.getFullName())
                        .weekStart(monday)
                        .weekEnd(sunday)
                        .hours(Math.round(WorkloadPolicy.weekHours(slotsByDoctor.getOrDefault(doc.getId(), List.of()), monday) * 10) / 10.0)
                        .maxHours(workloadPolicy.maxHoursPerWeek())
                        .build())
                .toList();
    }

    // =========================================================================
    // Hỗ trợ khung ca, giới hạn giờ, độ phủ
    // =========================================================================

    /**
     * Ca mới phải theo khung ca chuẩn: chọn theo mã ca (CA_SÁNG, CA_CHIỀU, CA_TỐI, CA_ĐÊM) thì giờ lấy theo khung,
     * không có mã ca thì giờ gửi lên phải trùng đúng một khung.
     */
    private ShiftTemplate resolveTemplate(String shiftType, LocalTime start, LocalTime end) {
        return ShiftTemplate.fromCode(shiftType)
                .or(() -> ShiftTemplate.fromTimes(start, end))
                .orElseThrow(() -> new BadRequestException("Giờ ca (" + start + " - " + end + ") không đúng khung ca chuẩn. "
                        + "Chỉ xếp theo các ca: Sáng 07:00–12:00, Chiều 12:00–17:00, Tối 17:00–22:00, Đêm 22:00–07:00 hôm sau"));
    }

    private WorkSchedule buildSchedule(Doctor doctor, ExaminationRoom room, ShiftTemplate template,
                                       ShiftTemplate.Segment segment, Integer maxPatients) {
        return WorkSchedule.builder()
                .doctor(doctor)
                .examinationRoom(room)
                .workDate(segment.date())
                .shiftType(template.code())
                .startTime(segment.start())
                .endTime(segment.end())
                .maxPatients(maxPatients)
                .currentBookedCount(0)
                .status("AVAILABLE")
                .build();
    }

    private void assertNoConflict(Doctor doctor, ExaminationRoom room, ShiftTemplate.Segment segment, Long excludeId) {
        if (workScheduleRepository.hasDoctorConflict(doctor.getId(), segment.date(), segment.start(), segment.end(), excludeId)) {
            throw new BadRequestException("Bác sĩ " + doctor.getFullName()
                    + " đã có ca làm việc khác trùng hoặc giao nhau với khung giờ này ngày " + segment.date());
        }
        if (workScheduleRepository.hasRoomConflict(room.getId(), segment.date(), segment.start(), segment.end(), excludeId)) {
            throw new BadRequestException("Phòng khám " + room.getRoomNumber() + " (" + room.getRoomName() + ")"
                    + " đã được xếp ca cho bác sĩ khác trong khung giờ này ngày " + segment.date());
        }
    }

    private void assertWorkload(Doctor doctor, List<TimeSlot> added, Set<Long> excludeIds) {
        LocalDate first = added.stream().map(s -> s.start().toLocalDate()).min(Comparator.naturalOrder()).orElseThrow();
        LocalDate last = added.stream().map(s -> s.start().toLocalDate()).max(Comparator.naturalOrder()).orElseThrow();
        List<TimeSlot> existing = workScheduleRepository
                .findDoctorSchedules(doctor.getId(), WorkloadPolicy.loadFrom(first), WorkloadPolicy.loadTo(last))
                .stream()
                .filter(ws -> !"CANCELLED".equals(ws.getStatus()))
                .filter(ws -> !excludeIds.contains(ws.getId()))
                .map(TimeSlot::of)
                .toList();
        workloadPolicy.findViolation(doctor.getFullName(), existing, added).ifPresent(message -> {
            throw new BadRequestException(message);
        });
    }

    /**
     * Bỏ các ca {@code removed} (thay bằng {@code replacement} nếu có) không được làm ca chuẩn nào
     * đang có bác sĩ trực kín thành có khoảng trống. Chỉ xét phần ca chưa diễn ra.
     */
    private void assertCoverageKept(List<WorkSchedule> removed, List<TimeSlot> replacement) {
        List<WorkSchedule> removedCounted = removed.stream().filter(this::countsForCoverage).toList();
        if (removedCounted.isEmpty()) return;

        LocalDate from = removedCounted.stream().map(WorkSchedule::getWorkDate).min(Comparator.naturalOrder()).orElseThrow().minusDays(1);
        LocalDate to = removedCounted.stream().map(WorkSchedule::getWorkDate).max(Comparator.naturalOrder()).orElseThrow().plusDays(1);
        Set<Long> removedIds = removed.stream().map(WorkSchedule::getId).collect(Collectors.toSet());

        List<WorkSchedule> active = workScheduleRepository.filterSchedules(from, to, null, null, null)
                .stream().filter(this::countsForCoverage).toList();
        List<TimeSlot> before = active.stream().map(TimeSlot::of).toList();
        List<TimeSlot> after = new ArrayList<>(active.stream()
                .filter(ws -> !removedIds.contains(ws.getId())).map(TimeSlot::of).toList());
        after.addAll(replacement);

        LocalDateTime now = LocalDateTime.now();
        for (WorkSchedule ws : removedCounted) {
            TimeSlot slot = TimeSlot.of(ws);
            for (LocalDate d = slot.start().toLocalDate().minusDays(1); !d.isAfter(slot.end().toLocalDate()); d = d.plusDays(1)) {
                for (ShiftTemplate template : ShiftTemplate.values()) {
                    LocalDateTime shiftFrom = template.startAt(d);
                    LocalDateTime shiftTo = template.endAt(d);
                    if (!slot.overlaps(shiftFrom, shiftTo) || !shiftTo.isAfter(now)) continue;
                    LocalDateTime checkFrom = shiftFrom.isAfter(now) ? shiftFrom : now;
                    if (CoverageCalculator.isCovered(before, checkFrom, shiftTo)
                            && !CoverageCalculator.isCovered(after, checkFrom, shiftTo)) {
                        throw new BadRequestException("Ca " + template.label() + " ngày " + d.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                                + " sẽ không còn bác sĩ nào trực. Hãy xếp bác sĩ khác vào ca này trước, "
                                + "hoặc dùng Sửa ca để đổi sang bác sĩ khác thay vì huỷ.");
                    }
                }
            }
        }
    }

    /** Ca tính vào độ phủ 24/24: còn hiệu lực, có bác sĩ, ở phòng khám (không tính phòng cận lâm sàng). */
    private boolean countsForCoverage(WorkSchedule ws) {
        if ("CANCELLED".equals(ws.getStatus()) || ws.getDoctor() == null) return false;
        ExaminationRoom room = ws.getExaminationRoom();
        return room == null || room.getRoomType() == null || "KHAM".equals(room.getRoomType());
    }

    private boolean isNight(WorkSchedule ws) {
        return ShiftTemplate.isNightSegment(ws.getShiftType(), ws.getStartTime(), ws.getEndTime());
    }

    /** Nửa còn lại của ca Đêm (22:00–24:00 ngày D đi với 00:00–07:00 ngày D+1), cùng bác sĩ và phòng. */
    private Optional<WorkSchedule> findNightPair(WorkSchedule ws) {
        if (!isNight(ws) || ws.getDoctor() == null) return Optional.empty();
        boolean firstHalf = ShiftTemplate.DEM.start().equals(ws.getStartTime());
        LocalDate pairDate = firstHalf ? ws.getWorkDate().plusDays(1) : ws.getWorkDate().minusDays(1);
        LocalTime pairStart = firstHalf ? LocalTime.MIDNIGHT : ShiftTemplate.DEM.start();
        Long roomId = ws.getExaminationRoom() != null ? ws.getExaminationRoom().getId() : null;
        return workScheduleRepository.findDoctorSchedules(ws.getDoctor().getId(), pairDate, pairDate).stream()
                .filter(p -> !p.getId().equals(ws.getId()))
                .filter(p -> !"CANCELLED".equals(p.getStatus()))
                .filter(p -> pairStart.equals(p.getStartTime()) && isNight(p))
                .filter(p -> roomId == null || (p.getExaminationRoom() != null && roomId.equals(p.getExaminationRoom().getId())))
                .findFirst();
    }

    private static String formatRange(TimeSlot slot) {
        DateTimeFormatter hm = DateTimeFormatter.ofPattern("HH:mm");
        return slot.start().format(hm) + "–" + slot.end().format(hm);
    }

    @Transactional(readOnly = true)
    public List<ExaminationRoomResponse> getAllExaminationRooms() {
        return examinationRoomRepository.findExamRooms().stream()
                .map(room -> ExaminationRoomResponse.builder()
                        .id(room.getId())
                        .roomNumber(room.getRoomNumber())
                        .roomName(room.getRoomName())
                        .floor(room.getFloor())
                        .roomType(room.getRoomType() == null ? "KHAM" : room.getRoomType())
                        .build())
                .collect(Collectors.toList());
    }

    // Ca bác sĩ chỉ xếp vào phòng khám, phòng cận lâm sàng dành cho lịch KTV
    private ExaminationRoom findExamRoom(Long roomId) {
        ExaminationRoom room = examinationRoomRepository.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Phòng khám", "id", roomId));
        if (room.getRoomType() != null && !"KHAM".equals(room.getRoomType())) {
            throw new BadRequestException("Phòng " + room.getRoomNumber() + " là phòng cận lâm sàng, không xếp ca bác sĩ");
        }
        return room;
    }

    private void validateNotPastDate(LocalDate workDate) {
        if (workDate.isBefore(LocalDate.now())) {
            throw new BadRequestException("Không thể xếp ca vào ngày đã qua (" + workDate + ")");
        }
    }

    private Doctor getCurrentDoctor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new BadRequestException("Không xác định được tài khoản bác sĩ đang đăng nhập");
        }
        User user = userRepository.findByUsername(auth.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User", "username", auth.getName()));
        if (!(user.getPerson() instanceof Doctor doctor)) {
            throw new BadRequestException("Tài khoản hiện tại không gắn với hồ sơ bác sĩ");
        }
        return doctor;
    }

    // Ca chưa huỷ nào cùng ngày có khung giờ giao nhau với [startTime, endTime)
    private boolean hasOverlap(List<WorkSchedule> schedules, LocalDate date, LocalTime startTime, LocalTime endTime) {
        return schedules.stream()
                .filter(ws -> !"CANCELLED".equals(ws.getStatus()))
                .filter(ws -> date.equals(ws.getWorkDate()))
                .anyMatch(ws -> ws.getStartTime().isBefore(endTime) && ws.getEndTime().isAfter(startTime));
    }

    private WorkScheduleResponse mapToResponse(WorkSchedule schedule) {
        Doctor doc = schedule.getDoctor();
        ExaminationRoom room = schedule.getExaminationRoom();
        int booked = schedule.getCurrentBookedCount() != null ? schedule.getCurrentBookedCount() : 0;
        int max = schedule.getMaxPatients() != null ? schedule.getMaxPatients() : 0;
        int remaining = Math.max(0, max - booked);

        return WorkScheduleResponse.builder()
                .id(schedule.getId())
                .workDate(schedule.getWorkDate())
                .shiftType(schedule.getShiftType())
                .startTime(schedule.getStartTime())
                .endTime(schedule.getEndTime())
                .maxPatients(schedule.getMaxPatients())
                .currentBookedCount(booked)
                .remainingSlots(remaining)
                .status(schedule.getStatus())
                .doctorId(doc != null ? doc.getId() : null)
                .doctorName(doc != null ? doc.getFullName() : null)
                .academicTitle(doc != null ? doc.getAcademicTitle() : null)
                .specialtyId(doc != null && doc.getSpecialty() != null ? doc.getSpecialty().getId() : null)
                .specialtyName(doc != null && doc.getSpecialty() != null ? doc.getSpecialty().getName() : null)
                .examinationRoomId(room != null ? room.getId() : null)
                .roomNumber(room != null ? room.getRoomNumber() : null)
                .roomName(room != null ? room.getRoomName() : null)
                .floor(room != null ? room.getFloor() : null)
                .build();
    }

    // =========================================================================
    // Hỗ trợ phân hệ Hàng đợi (Queue) tra cứu ca trực theo chuẩn kiến trúc phân tầng
    // =========================================================================

    @Transactional(readOnly = true)
    public List<WorkSchedule> getActiveDoctorSchedulesToday(Long doctorId) {
        LocalDate today = LocalDate.now();
        return workScheduleRepository.findDoctorSchedules(doctorId, today, today).stream()
                .filter(ws -> !"CANCELLED".equals(ws.getStatus()))
                .filter(ws -> ws.getExaminationRoom() != null)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public Optional<WorkSchedule> findOnDutySchedule(Long roomId, LocalDate date, LocalTime time) {
        return workScheduleRepository.findByExaminationRoomIdAndWorkDate(roomId, date).stream()
                .filter(ws -> !"CANCELLED".equals(ws.getStatus()))
                .filter(ws -> ws.getEndTime() == null || ws.getEndTime().isAfter(time))
                .min(Comparator.comparing(WorkSchedule::getStartTime, Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    @Transactional(readOnly = true)
    public boolean isDoctorOnDutyInRoom(Long doctorId, Long roomId, LocalDate date) {
        return workScheduleRepository.findByExaminationRoomIdAndWorkDate(roomId, date).stream()
                .filter(ws -> !"CANCELLED".equals(ws.getStatus()))
                .anyMatch(ws -> ws.getDoctor() != null && doctorId.equals(ws.getDoctor().getId()));
    }

    // Khách vãng lai được cấp số cũng chiếm 1 chỗ của ca trực, để trang đặt lịch online thấy đúng số chỗ còn lại.
    // Không chặn khi ca đã đầy: người đã có mặt tại phòng khám vẫn được tiếp đón, ca chỉ ngừng nhận đặt online.
    @Transactional
    public WorkSchedule occupySlot(Long scheduleId) {
        WorkSchedule schedule = lockFresh(scheduleId);
        if (schedule == null) return null;
        int booked = (schedule.getCurrentBookedCount() != null ? schedule.getCurrentBookedCount() : 0) + 1;
        schedule.setCurrentBookedCount(booked);
        if (!"CANCELLED".equals(schedule.getStatus())
                && schedule.getMaxPatients() != null
                && booked >= schedule.getMaxPatients()) {
            schedule.setStatus("FULL");
        }
        return workScheduleRepository.save(schedule);
    }

    // Chuyển chỗ đang chiếm từ ca này sang ca khác (khi chuyển phòng vé vãng lai)
    @Transactional
    public WorkSchedule moveSlot(Long fromScheduleId, Long toScheduleId) {
        if (fromScheduleId.equals(toScheduleId)) {
            return workScheduleRepository.findById(toScheduleId).orElse(null);
        }
        // Khoá theo thứ tự id để hai lượt chuyển ngược chiều nhau không chờ khoá lẫn nhau (deadlock)
        if (fromScheduleId < toScheduleId) {
            releaseSlot(fromScheduleId);
            return occupySlot(toScheduleId);
        }
        WorkSchedule target = occupySlot(toScheduleId);
        releaseSlot(fromScheduleId);
        return target;
    }

    // Trả lại 1 chỗ trống trên ca trực khi hủy vé hàng đợi (vé gắn lịch hẹn online hoặc vé vãng lai)
    @Transactional
    public void releaseSlot(Long scheduleId) {
        WorkSchedule schedule = lockFresh(scheduleId);
        if (schedule == null) return;
        int booked = schedule.getCurrentBookedCount() != null ? schedule.getCurrentBookedCount() : 0;
        schedule.setCurrentBookedCount(Math.max(0, booked - 1));
        if ("FULL".equals(schedule.getStatus())
                && schedule.getMaxPatients() != null
                && schedule.getCurrentBookedCount() < schedule.getMaxPatients()) {
            schedule.setStatus("AVAILABLE");
        }
        workScheduleRepository.save(schedule);
    }

    // Khoá dòng ca làm việc và đọc lại số đã đặt mới nhất từ DB.
    // Ca thường đã được nạp trong giao dịch (vd. lúc tìm ca đang trực); khi đó truy vấn khoá trả về đúng đối tượng cũ
    // mà không cập nhật dữ liệu, nên phải refresh để không cộng/trừ trên số đã cũ.
    private WorkSchedule lockFresh(Long scheduleId) {
        WorkSchedule schedule = workScheduleRepository.findById(scheduleId).orElse(null);
        if (schedule != null) {
            entityManager.refresh(schedule, LockModeType.PESSIMISTIC_WRITE);
        }
        return schedule;
    }
}

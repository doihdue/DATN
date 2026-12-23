package com.demo.be.service;

import com.demo.be.dto.request.CheckInRequest;
import com.demo.be.email.event.QueueTurnApproachingEvent;
import com.demo.be.dto.response.*;
import com.demo.be.exception.BadRequestException;
import com.demo.be.exception.ResourceNotFoundException;
import com.demo.be.model.*;
import com.demo.be.realtime.RealtimeBroadcast;
import com.demo.be.schedule.BusinessDay;
import com.demo.be.repository.*;
import com.demo.be.security.AccessGuard;
import com.demo.be.service.WorkScheduleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Set;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class QueueService {

    // Các trạng thái vé vẫn đang chiếm chỗ trong hàng đợi (bao gồm cả bệnh nhân đang chờ/có kết quả xét nghiệm)
    private static final Set<String> ACTIVE_TICKET_STATUSES = Set.of(
            "WAITING", "CALLED", "IN_PROGRESS", "SKIPPED", "WAITING_FOR_RESULTS", "RESULTS_READY");

    private static final String EXAM_ROOM_TYPE = "KHAM";
    // Gửi email "sắp đến lượt" khi số người chờ phía trước <= ngưỡng này
    static final int TURN_REMINDER_AHEAD_THRESHOLD = 2;
    static final int MAX_SELF_CHECK_INS_PER_PHONE_PER_DAY = 3;
    // Lịch hẹn còn chờ check-in: bệnh nhân lấy số online cho bản thân sẽ được gắn vào lịch hẹn này
    private static final Set<String> SELF_CHECK_IN_APPOINTMENT_STATUSES = Set.of("PENDING", "CONFIRMED");
    // SĐT Việt Nam: 0 + 9-10 chữ số (di động 10 số, cố định 11 số)
    private static final java.util.regex.Pattern VN_PHONE = java.util.regex.Pattern.compile("^0\\d{9,10}$");

    private final QueueTicketRepository queueTicketRepository;
    private final ExaminationRoomRepository examinationRoomRepository;
    private final DoctorRepository doctorRepository;
    private final PatientRepository patientRepository;
    private final UserRepository userRepository;
    private final WorkScheduleService workScheduleService;
    private final AppointmentRepository appointmentRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final AccessGuard accessGuard;
    private final ApplicationEventPublisher eventPublisher;
    private final WaitTimeEstimator waitTimeEstimator;

    @Transactional
    public QueueTicketResponse checkIn(CheckInRequest request) {
        QueueTicket ticket = issueTicket(request, true);
        return mapToResponse(ticket, waitTimeEstimator.forecastRoom(ticket.getExaminationRoom().getId()));
    }

    @Transactional
    public MyTicketStatusResponse selfCheckIn(CheckInRequest request) {
        QueueTicket ticket = issueTicket(request, false);
        return getMyTicketStatus(ticket.getTicketNumber());
    }

    // staffDesk = false (bệnh nhân tự lấy số): bỏ qua mã bệnh nhân, bác sĩ, cờ cấp cứu, lịch hẹn
    // và không sửa hồ sơ bệnh nhân có sẵn, vì endpoint này không yêu cầu đăng nhập
    private QueueTicket issueTicket(CheckInRequest request, boolean staffDesk) {
        // today: ngày lịch thật (tìm ca trực, lịch hẹn); queueDay: ngày làm việc của hàng đợi (từ 07:00 đến 07:00 hôm sau)
        LocalDate today = LocalDate.now();
        LocalTime now = LocalTime.now();
        LocalDate queueDay = BusinessDay.today();

        // Bệnh nhân đăng nhập lấy số cho chính mình: gắn vé vào hồ sơ của tài khoản thay vì dò theo tên + SĐT,
        // tránh sinh hồ sơ trùng khi tên gõ trên form lệch với hồ sơ (dấu, viết tắt...)
        Patient accountPatient = null;
        if (!staffDesk && Boolean.TRUE.equals(request.getForSelf())) {
            accountPatient = accessGuard.currentPatient()
                    .orElseThrow(() -> new BadRequestException(
                            "Vui lòng đăng nhập bằng tài khoản bệnh nhân để lấy số cho chính mình"));
            request.setPatientName(accountPatient.getFullName());
            request.setPatientPhone(pickAccountPhone(accountPatient, request.getPatientPhone()));
            request.setPatientDob(null);
            request.setPatientYearOfBirth(null);
            request.setPatientGender(accountPatient.getGender());
        }

        if (!staffDesk) {
            request.setPatientPhone(normalizeSelfCheckInPhone(request.getPatientPhone()));
        }

        // Khoá phòng trong suốt giao dịch: các lượt cấp số cho cùng phòng được xử lý tuần tự
        ExaminationRoom room = examinationRoomRepository.findByIdForUpdate(request.getExaminationRoomId())
                .orElseThrow(() -> new ResourceNotFoundException("Phòng khám", "id", request.getExaminationRoomId()));

        if (!staffDesk) {
            // Lấy số online chỉ dành cho phòng khám bác sĩ, không cho xếp thẳng vào phòng xét nghiệm / CĐHA
            if (room.getRoomType() != null && !EXAM_ROOM_TYPE.equals(room.getRoomType())) {
                throw new BadRequestException("Phòng " + room.getRoomNumber() + " không nhận lấy số khám trực tuyến");
            }
            // Giới hạn số vé online mỗi SĐT/ngày (người nhà dùng chung SĐT vẫn lấy được vài số)
            long issuedForPhone = queueTicketRepository.countByTicketDateAndPatientPhone(queueDay, request.getPatientPhone());
            if (issuedForPhone >= MAX_SELF_CHECK_INS_PER_PHONE_PER_DAY) {
                throw new BadRequestException("Số điện thoại này đã lấy " + issuedForPhone
                        + " số trong hôm nay. Vui lòng liên hệ quầy tiếp đón để được hỗ trợ.");
            }
        }

        // Lấy số cho bản thân khi có lịch hẹn hôm nay: gắn vé vào lịch hẹn (đúng phòng đã hẹn) thay vì cấp số vãng lai,
        // để lịch hẹn không bị kẹt ở trạng thái chờ và lễ tân không phải check-in lại
        Appointment selfAppointment = accountPatient != null
                ? findSelfCheckInAppointment(accountPatient, room, today)
                : null;

        WorkSchedule onDutySchedule = findOnDutySchedule(room.getId(), today, now)
                .orElseThrow(() -> new BadRequestException("Phòng " + room.getRoomNumber()
                        + " không còn ca trực nào trong hôm nay, vui lòng chọn phòng khác"));

        Doctor doctor = null;
        if (staffDesk && request.getDoctorId() != null) {
            doctor = doctorRepository.findById(request.getDoctorId()).orElse(null);
        }
        if (doctor == null && selfAppointment != null) {
            doctor = selfAppointment.getDoctor();
        }
        if (doctor == null) {
            doctor = onDutySchedule.getDoctor();
        }

        LocalDate dob = request.getPatientDob();
        if (dob == null && request.getPatientYearOfBirth() != null) {
            dob = LocalDate.of(request.getPatientYearOfBirth(), 1, 1);
        }
        Integer yearOfBirth = request.getPatientYearOfBirth();
        if (yearOfBirth == null && dob != null) {
            yearOfBirth = dob.getYear();
        }

        String requestedGender = (request.getPatientGender() != null && !request.getPatientGender().isBlank())
                ? request.getPatientGender().trim() : "Chưa rõ";

        Patient patient = accountPatient;
        if (staffDesk && request.getPatientId() != null) {
            patient = patientRepository.findById(request.getPatientId()).orElse(null);
        }

        // Tìm theo Số điện thoại + Họ tên nếu không truyền ID cụ thể.
        // Không khớp chỉ theo SĐT vì người nhà (bố mẹ - con) thường dùng chung 1 số điện thoại.
        if (patient == null && request.getPatientPhone() != null && !request.getPatientPhone().trim().isEmpty()) {
            String requestedName = request.getPatientName().trim();
            patient = patientRepository.findByPhoneNumber(request.getPatientPhone().trim()).stream()
                    .filter(p -> p.getFullName() != null && p.getFullName().trim().equalsIgnoreCase(requestedName))
                    .findFirst()
                    .orElse(null);
        }

        // Lấy số online cho người khác: không cho gắn vé vào hồ sơ đã có tài khoản của người khác
        // chỉ vì biết họ tên + SĐT (tránh chiếm số trong ngày, hiện vé lạ và gửi email cho chủ tài khoản)
        if (!staffDesk && accountPatient == null && patient != null && patient.getUser() != null) {
            Long matchedPatientId = patient.getId();
            boolean ownRecord = accessGuard.currentPatient()
                    .map(current -> current.getId() != null && current.getId().equals(matchedPatientId))
                    .orElse(false);
            if (!ownRecord) {
                throw new BadRequestException("Người khám này đã có tài khoản bệnh nhân trên hệ thống. "
                        + "Vui lòng đăng nhập bằng tài khoản đó để lấy số, hoặc liên hệ quầy tiếp đón.");
            }
        }

        boolean existingPatient = patient != null;
        if (patient == null) {
            // Tạo mới bệnh nhân với thông tin tiếp đón.
            // Lấy số online: ngày sinh tự khai chỉ ghi trên vé, không lưu vào hồ sơ để lần sau không được tính ưu tiên tuổi
            patient = Patient.builder()
                    .fullName(request.getPatientName().trim())
                    .gender(requestedGender)
                    .dateOfBirth(staffDesk ? dob : null)
                    .emergencyContactPhone(request.getPatientPhone().trim())
                    .bloodGroup(null)
                    .build();
            patient = patientRepository.save(patient);
        }

        // Lấy số online: hồ sơ có sẵn ngày sinh thì dùng hồ sơ, không dùng ngày sinh tự khai trên form
        if (!staffDesk && existingPatient && patient.getDateOfBirth() != null) {
            dob = patient.getDateOfBirth();
            yearOfBirth = dob.getYear();
        }

        if (dob == null && patient.getDateOfBirth() != null) {
            dob = patient.getDateOfBirth();
            if (yearOfBirth == null) {
                yearOfBirth = dob.getYear();
            }
        }

        // Năm sinh dùng để cộng điểm ưu tiên tuổi: lấy số online chỉ tin ngày sinh trong hồ sơ có sẵn
        Integer priorityYearOfBirth = staffDesk ? yearOfBirth
                : (existingPatient && patient.getDateOfBirth() != null ? patient.getDateOfBirth().getYear() : null);

        // Mỗi bệnh nhân chỉ giữ 1 số còn hiệu lực trong ngày
        Optional<QueueTicket> activeTicket = queueTicketRepository.findPatientActiveTickets(
                queueDay, patient.getId(), ACTIVE_TICKET_STATUSES).stream().findFirst();
        if (activeTicket.isPresent()) {
            if (!staffDesk) {
                // Endpoint công khai: không tiết lộ số vé / phòng của người khác cho ai chỉ biết họ tên + SĐT
                throw new BadRequestException("Người khám này đã có số thứ tự còn hiệu lực trong hôm nay. "
                        + "Vui lòng tra cứu tại mục Phiếu khám của tôi hoặc liên hệ quầy tiếp đón.");
            }
            QueueTicket existing = activeTicket.get();
            String existingRoom = existing.getExaminationRoom() != null ? existing.getExaminationRoom().getRoomNumber() : "?";
            throw new BadRequestException("Bệnh nhân " + patient.getFullName() + " đã có số " + existing.getTicketNumber()
                    + " tại phòng " + existingRoom + " (" + existing.getStatus() + ") hôm nay. "
                    + "Hãy huỷ hoặc chuyển phòng cho số cũ thay vì cấp số mới.");
        }

        // Sinh số thứ tự vé khám theo định dạng [Mã phòng]-[Số thứ tự trong ngày], ví dụ: P.101 -> P101-001
        String ticketNumber = nextTicketNumber(room, queueDay);

        // Tính điểm ưu tiên (Priority Score Algorithm)
        int priorityScore = 0;
        boolean isEmergency = staffDesk && Boolean.TRUE.equals(request.getIsEmergency());
        boolean hasAppointment = staffDesk ? request.getAppointmentId() != null : selfAppointment != null;
        if (staffDesk && hasAppointment) {
            assertValidAppointment(request.getAppointmentId(), patient, today);
        }

        if (isEmergency) {
            priorityScore += 100; // Cấp cứu: lên đầu ngay lập tức
        }

        int currentYear = today.getYear();
        if (priorityYearOfBirth != null) {
            int age = currentYear - priorityYearOfBirth;
            if (age >= 70 || age <= 6) {
                priorityScore += 30; // Ưu tiên người cao tuổi & trẻ nhỏ
            }
        }

        if (hasAppointment) {
            priorityScore += 20; // Ưu tiên bệnh nhân đã đặt trước
        }

        // Vé vãng lai chiếm 1 chỗ của ca đang trực; vé đi từ lịch hẹn thì lịch hẹn đã giữ chỗ từ lúc đặt
        WorkSchedule slotSchedule = hasAppointment ? null : workScheduleService.occupySlot(onDutySchedule.getId());

        QueueTicket ticket = QueueTicket.builder()
                .ticketNumber(ticketNumber)
                .ticketDate(queueDay)
                .examinationRoom(room)
                .slotSchedule(slotSchedule)
                .doctor(doctor)
                .patient(patient)
                .patientName(request.getPatientName().trim())
                .patientPhone(request.getPatientPhone().trim())
                .patientDob(dob)
                .patientYearOfBirth(yearOfBirth)
                .patientGender(patient.getGender() != null ? patient.getGender() : requestedGender)
                .isEmergency(isEmergency)
                .hasAppointment(hasAppointment)
                .priorityScore(priorityScore)
                .status("WAITING")
                .checkInTime(now)
                .notes(selfAppointment != null ? appointmentNote(selfAppointment, request.getNotes()) : request.getNotes())
                .build();

        QueueTicket saved = queueTicketRepository.save(ticket);
        // Dự đoán lúc lấy số được lưu lại để sau này so với thời gian chờ thực tế
        recordWaitEstimate(saved);

        if (selfAppointment != null) {
            selfAppointment.setQueueTicket(saved);
            selfAppointment.setStatus("CHECKED_IN");
            if (selfAppointment.getConfirmedAt() == null) {
                selfAppointment.setConfirmedAt(java.time.LocalDateTime.now());
            }
            appointmentRepository.save(selfAppointment);
            saved.setAppointment(selfAppointment);
            log.info("-> Lấy số online gắn với lịch hẹn {} -> vé {}", selfAppointment.getAppointmentCode(), ticketNumber);
        }
        log.info("-> Tiếp đón thành công: Vé số {} cho bệnh nhân {} (Điểm ưu tiên: {})", 
                ticketNumber, request.getPatientName(), priorityScore);

        // Broadcast sự kiện Real-time qua WebSocket
        broadcastQueueEvent("TICKET_CREATED", saved, "Đã cấp số thứ tự mới: " + ticketNumber);

        return saved;
    }

    // Chuẩn hoá SĐT lấy số online về dạng 0xxxxxxxxx (bỏ khoảng trắng, dấu chấm, gạch; +84 -> 0) rồi kiểm tra định dạng
    static String normalizeSelfCheckInPhone(String rawPhone) {
        String phone = rawPhone == null ? "" : rawPhone.replaceAll("[\\s.\\-()]", "");
        if (phone.startsWith("+84")) {
            phone = "0" + phone.substring(3);
        } else if (phone.startsWith("84") && phone.length() >= 11) {
            phone = "0" + phone.substring(2);
        }
        if (!VN_PHONE.matcher(phone).matches()) {
            throw new BadRequestException("Số điện thoại không hợp lệ (VD: 0912345678)");
        }
        return phone;
    }

    // SĐT trên hồ sơ tài khoản nếu hợp lệ, không thì dùng SĐT bệnh nhân nhập trên form
    private static String pickAccountPhone(Patient accountPatient, String formPhone) {
        String profilePhone = accountPatient.getPhoneNumber();
        if (profilePhone != null && !profilePhone.isBlank()) {
            try {
                return normalizeSelfCheckInPhone(profilePhone);
            } catch (BadRequestException ignored) {
                // SĐT hồ sơ sai định dạng: dùng SĐT trên form
            }
        }
        return formPhone;
    }

    /**
     * Lịch hẹn hôm nay (chưa check-in) của bệnh nhân tại phòng đã chọn.
     * Có lịch hẹn hôm nay nhưng ở phòng khác thì báo lỗi để bệnh nhân chọn đúng phòng đã hẹn.
     */
    private Appointment findSelfCheckInAppointment(Patient patient, ExaminationRoom room, LocalDate today) {
        if (patient.getId() == null) return null;
        List<Appointment> todays = appointmentRepository
                .findByPatientIdAndAppointmentDateAndStatusIn(patient.getId(), today, SELF_CHECK_IN_APPOINTMENT_STATUSES)
                .stream()
                .filter(a -> a.getQueueTicket() == null)
                .filter(a -> a.getWorkSchedule() != null && a.getWorkSchedule().getExaminationRoom() != null)
                .toList();
        if (todays.isEmpty()) return null;

        return todays.stream()
                .filter(a -> room.getId().equals(a.getWorkSchedule().getExaminationRoom().getId()))
                .min(Comparator.comparing(Appointment::getEstimatedStartTime,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .orElseThrow(() -> {
                    Appointment first = todays.get(0);
                    String rooms = todays.stream()
                            .map(a -> a.getWorkSchedule().getExaminationRoom().getRoomNumber())
                            .distinct()
                            .collect(Collectors.joining(", "));
                    return new BadRequestException("Bạn có lịch hẹn hôm nay (mã " + first.getAppointmentCode()
                            + ") tại phòng " + rooms + ". Vui lòng chọn đúng phòng đã hẹn để được ưu tiên theo lịch hẹn.");
                });
    }

    private static String appointmentNote(Appointment appointment, String patientNotes) {
        String note = "[Lịch hẹn " + appointment.getAppointmentCode() + "]";
        String extra = (patientNotes != null && !patientNotes.isBlank()) ? patientNotes.trim() : appointment.getReasonForVisit();
        String full = (extra != null && !extra.isBlank()) ? note + " " + extra : note;
        return full.length() > 500 ? full.substring(0, 500) : full; // cột notes tối đa 500 ký tự
    }

    // Chỉ cộng điểm "đã đặt lịch" khi lịch hẹn có thật, đúng ngày, đúng bệnh nhân và chưa huỷ / chưa khám
    private void assertValidAppointment(Long appointmentId, Patient patient, LocalDate today) {
        Appointment appointment = appointmentRepository.findById(appointmentId)
                .orElseThrow(() -> new BadRequestException("Lịch hẹn không tồn tại"));
        boolean samePatient = appointment.getPatient() != null && appointment.getPatient().getId().equals(patient.getId());
        boolean usable = !"CANCELLED".equals(appointment.getStatus()) && !"COMPLETED".equals(appointment.getStatus());
        if (!samePatient || !today.equals(appointment.getAppointmentDate()) || !usable) {
            throw new BadRequestException("Lịch hẹn " + appointment.getAppointmentCode()
                    + " không hợp lệ cho bệnh nhân này trong hôm nay");
        }
    }

    @Transactional
    public QueueTicketResponse callNext(Long roomId) {
        LocalDate today = BusinessDay.today();
        ExaminationRoom room = examinationRoomRepository.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Phòng khám", "id", roomId));
        assertCurrentDoctorOnDutyInRoom(roomId);
        assertNoTicketBeingCalled(roomId, today);

        // Lấy danh sách bệnh nhân đang chờ sắp xếp theo điểm ưu tiên DESC, giờ check-in ASC
        List<QueueTicket> waitingList = queueTicketRepository
                .findRoomQueueByStatus(today, roomId, "WAITING");

        if (waitingList.isEmpty()) {
            throw new BadRequestException("Không còn bệnh nhân nào đang chờ tại phòng " + room.getRoomNumber());
        }

        // Bệnh nhân có điểm ưu tiên cao nhất tiếp theo
        QueueTicket nextTicket = waitingList.get(0);
        LocalTime callTime = LocalTime.now();
        nextTicket.setStatus("CALLED");
        nextTicket.setCallTime(callTime);
        recordActualWait(nextTicket, callTime);

        QueueTicket saved = queueTicketRepository.save(nextTicket);
        log.info("-> Gọi số tiếp theo tại phòng {}: Vé {}", room.getRoomNumber(), saved.getTicketNumber());

        broadcastQueueEvent("TICKET_CALLED", saved, "Mời số " + saved.getTicketNumber() + " vào phòng " + room.getRoomNumber());
        notifyApproachingTurns(today, roomId);
        return mapToResponse(saved);
    }

    @Transactional
    public QueueTicketResponse startExamination(Long ticketId) {
        QueueTicket ticket = queueTicketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Vé khám", "id", ticketId));
        Long roomId = ticket.getExaminationRoom().getId();
        assertCurrentDoctorOnDutyInRoom(roomId);

        if (!"CALLED".equals(ticket.getStatus()) && !"RESULTS_READY".equals(ticket.getStatus())) {
            throw new BadRequestException("Chỉ vào khám được vé Đang gọi hoặc Có kết quả cận lâm sàng (trạng thái hiện tại: " + ticket.getStatus() + ")");
        }

        LocalDate ticketDate = ticket.getTicketDate() != null ? ticket.getTicketDate() : BusinessDay.today();
        List<QueueTicket> inProgress = queueTicketRepository.findRoomQueueByStatus(ticketDate, roomId, "IN_PROGRESS");
        if (!inProgress.isEmpty()) {
            throw new BadRequestException("Phòng đang khám " + inProgress.get(0).getTicketNumber() + ". Hãy hoàn tất bệnh nhân hiện tại trước.");
        }

        ticket.setStatus("IN_PROGRESS");
        // Vé quay lại đọc kết quả thì giữ nguyên giờ bắt đầu khám ban đầu
        if (ticket.getStartTime() == null) {
            ticket.setStartTime(LocalTime.now());
        }
        QueueTicket saved = queueTicketRepository.save(ticket);
        log.info("-> Bắt đầu khám vé {}", saved.getTicketNumber());

        broadcastQueueEvent("TICKET_STARTED", saved, "Đang khám số " + saved.getTicketNumber());
        return mapToResponse(saved);
    }

    @Transactional
    public QueueTicketResponse skipTicket(Long ticketId) {
        QueueTicket ticket = queueTicketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Vé khám", "id", ticketId));
        assertCurrentDoctorOnDutyInRoom(ticket.getExaminationRoom().getId());

        if (!"CALLED".equals(ticket.getStatus())) {
            throw new BadRequestException("Chỉ có thể đánh dấu vắng mặt cho số đang được gọi");
        }

        ticket.setStatus("SKIPPED");
        QueueTicket saved = queueTicketRepository.save(ticket);
        log.info("-> Bỏ qua lượt vé {}", saved.getTicketNumber());

        broadcastQueueEvent("TICKET_SKIPPED", saved, "Bỏ qua lượt số " + saved.getTicketNumber());
        return mapToResponse(saved);
    }

    @Transactional
    public QueueTicketResponse recallTicket(Long ticketId) {
        QueueTicket ticket = queueTicketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Vé khám", "id", ticketId));
        Long roomId = ticket.getExaminationRoom().getId();
        assertCurrentDoctorOnDutyInRoom(roomId);

        if (!"SKIPPED".equals(ticket.getStatus())) {
            throw new BadRequestException("Chỉ có thể gọi lại số đang nằm trong danh sách nhỡ lượt");
        }
        assertNoTicketBeingCalled(roomId, ticket.getTicketDate());

        ticket.setStatus("CALLED");
        ticket.setCallTime(LocalTime.now());
        QueueTicket saved = queueTicketRepository.save(ticket);
        log.info("-> Gọi lại vé đã nhỡ {}", saved.getTicketNumber());

        broadcastQueueEvent("TICKET_RECALLED", saved, "Gọi lại số nhỡ " + saved.getTicketNumber());
        return mapToResponse(saved);
    }

    @Transactional
    public QueueTicketResponse requeueTicket(Long ticketId) {
        QueueTicket ticket = queueTicketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Vé khám", "id", ticketId));

        if (!"SKIPPED".equals(ticket.getStatus())) {
            throw new BadRequestException("Chỉ có thể đưa lại hàng đợi cho số đang nhỡ lượt (trạng thái hiện tại: " + ticket.getStatus() + ")");
        }

        // Người bệnh vắng mặt đã quay lại: xếp lên đầu nhóm thường (vẫn đứng sau các ca cấp cứu)
        if (!Boolean.TRUE.equals(ticket.getIsEmergency())) {
            int topNormalScore = queueTicketRepository
                    .findRoomQueueByStatus(
                            ticket.getTicketDate(), ticket.getExaminationRoom().getId(), "WAITING").stream()
                    .filter(t -> !Boolean.TRUE.equals(t.getIsEmergency()))
                    .mapToInt(t -> t.getPriorityScore() != null ? t.getPriorityScore() : 0)
                    .max()
                    .orElse(0);
            int currentScore = ticket.getPriorityScore() != null ? ticket.getPriorityScore() : 0;
            ticket.setPriorityScore(Math.max(currentScore, topNormalScore + 1));
        }

        ticket.setStatus("WAITING");
        String requeueNote = "[Đã quay lại, đưa lại hàng đợi]";
        ticket.setNotes(ticket.getNotes() != null ? ticket.getNotes() + " " + requeueNote : requeueNote);

        QueueTicket saved = queueTicketRepository.save(ticket);
        recordWaitEstimate(saved);
        log.info("-> Đưa vé nhỡ lượt {} trở lại hàng đợi (điểm ưu tiên mới: {})", saved.getTicketNumber(), saved.getPriorityScore());

        broadcastQueueEvent("TICKET_REQUEUED", saved, "Số " + saved.getTicketNumber() + " đã được đưa lại hàng đợi");
        notifyApproachingTurns(saved.getTicketDate(), saved.getExaminationRoom().getId());
        return mapToResponse(saved);
    }

    @Transactional
    public QueueTicketResponse setEmergency(Long ticketId) {
        QueueTicket ticket = queueTicketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Vé khám", "id", ticketId));
        accessGuard.assertDoctorWorksInRoom(ticket.getExaminationRoom());

        if (!"WAITING".equals(ticket.getStatus()) && !"SKIPPED".equals(ticket.getStatus())) {
            throw new BadRequestException("Chỉ đánh dấu khẩn cấp được vé đang Chờ hoặc Nhỡ lượt (trạng thái hiện tại: " + ticket.getStatus() + ")");
        }
        // Vé đã là cấp cứu thì bấm lại không cộng dồn thêm điểm
        if (Boolean.TRUE.equals(ticket.getIsEmergency())) {
            return mapToResponse(ticket);
        }

        ticket.setIsEmergency(true);
        int currentScore = ticket.getPriorityScore() != null ? ticket.getPriorityScore() : 0;
        ticket.setPriorityScore(currentScore + 100);
        QueueTicket saved = queueTicketRepository.save(ticket);
        recordWaitEstimate(saved);
        log.info("-> Đặt ưu tiên khẩn cấp cho vé {}", saved.getTicketNumber());

        broadcastQueueEvent("TICKET_EMERGENCY", saved, "Ưu tiên cấp cứu số " + saved.getTicketNumber());
        notifyApproachingTurns(saved.getTicketDate(), saved.getExaminationRoom().getId());
        return mapToResponse(saved);
    }

    /**
     * Huỷ ưu tiên cấp cứu (bấm nhầm hoặc đánh giá lại). Chỉ áp dụng khi bệnh nhân chưa được gọi vào khám.
     * Trừ đúng 100 điểm đã cộng nên vé trở về vị trí cũ; lý do được ghi vào ghi chú của vé để tra cứu.
     */
    @Transactional
    public QueueTicketResponse cancelEmergency(Long ticketId, String reason) {
        QueueTicket ticket = queueTicketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Vé khám", "id", ticketId));
        accessGuard.assertDoctorWorksInRoom(ticket.getExaminationRoom());

        if (reason == null || reason.isBlank()) {
            throw new BadRequestException("Vui lòng nhập lý do huỷ cấp cứu");
        }
        if (!Boolean.TRUE.equals(ticket.getIsEmergency())) {
            throw new BadRequestException("Vé " + ticket.getTicketNumber() + " không ở trạng thái cấp cứu");
        }
        if (!"WAITING".equals(ticket.getStatus()) && !"SKIPPED".equals(ticket.getStatus())) {
            throw new BadRequestException("Chỉ huỷ cấp cứu được khi bệnh nhân chưa được gọi vào khám (trạng thái hiện tại: "
                    + ticket.getStatus() + ")");
        }

        ticket.setIsEmergency(false);
        int currentScore = ticket.getPriorityScore() != null ? ticket.getPriorityScore() : 0;
        ticket.setPriorityScore(Math.max(0, currentScore - 100));

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String actor = auth != null ? auth.getName() : "hệ thống";
        String note = String.format("[Huỷ cấp cứu %s bởi %s: %s]",
                LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")), actor, reason.trim());
        ticket.setNotes(ticket.getNotes() != null && !ticket.getNotes().isBlank() ? ticket.getNotes() + " " + note : note);

        QueueTicket saved = queueTicketRepository.save(ticket);
        recordWaitEstimate(saved);
        log.info("-> Huỷ ưu tiên cấp cứu vé {} (lý do: {})", saved.getTicketNumber(), reason);

        broadcastQueueEvent("TICKET_EMERGENCY_CANCELLED", saved, "Huỷ ưu tiên cấp cứu số " + saved.getTicketNumber());
        return mapToResponse(saved);
    }

    @Transactional
    public QueueTicketResponse transferTicket(Long ticketId, Long targetRoomId, String reason) {
        QueueTicket ticket = queueTicketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Vé khám", "id", ticketId));
        accessGuard.assertDoctorWorksInRoom(ticket.getExaminationRoom());

        if (!"WAITING".equals(ticket.getStatus()) && !"SKIPPED".equals(ticket.getStatus())) {
            throw new BadRequestException("Chỉ có thể chuyển phòng cho lượt khám đang chờ hoặc nhỡ lượt (trạng thái hiện tại: " + ticket.getStatus() + ")");
        }

        ExaminationRoom oldRoom = ticket.getExaminationRoom();
        if (oldRoom != null && oldRoom.getId().equals(targetRoomId)) {
            throw new BadRequestException("Lượt khám hiện đã thuộc phòng khám này!");
        }

        ExaminationRoom newRoom = examinationRoomRepository.findById(targetRoomId)
                .orElseThrow(() -> new ResourceNotFoundException("Phòng khám đích", "id", targetRoomId));

        // Tìm bác sĩ đang trực tại phòng đích hôm nay
        LocalDate today = LocalDate.now();
        WorkSchedule newSchedule = findOnDutySchedule(newRoom.getId(), today, LocalTime.now())
                .orElseThrow(() -> new BadRequestException("Phòng " + newRoom.getRoomNumber()
                        + " không còn ca trực nào trong hôm nay, không thể chuyển bệnh nhân sang"));
        Doctor newDoctor = newSchedule.getDoctor();

        String oldRoomNum = oldRoom != null ? oldRoom.getRoomNumber() : "Chưa rõ";
        String noteTransfer = String.format("[Chuyển từ %s -> %s: %s]", oldRoomNum, newRoom.getRoomNumber(),
                (reason != null && !reason.trim().isEmpty()) ? reason.trim() : "Điều phối tải");

        String newNotes = ticket.getNotes() != null ? ticket.getNotes() + " " + noteTransfer : noteTransfer;

        // Vé vãng lai: trả chỗ ở ca cũ, chiếm chỗ ở ca đang trực của phòng mới
        if (ticket.getSlotSchedule() != null) {
            ticket.setSlotSchedule(workScheduleService.moveSlot(ticket.getSlotSchedule().getId(), newSchedule.getId()));
        }

        ticket.setExaminationRoom(newRoom);
        ticket.setDoctor(newDoctor);
        ticket.setStatus("WAITING"); // Đưa vào hàng chờ phòng mới
        ticket.setNotes(newNotes);
        // Sang hàng đợi phòng mới thì vị trí thay đổi, cho phép báo lại khi sắp đến lượt ở phòng mới
        ticket.setTurnReminderSent(false);

        QueueTicket saved = queueTicketRepository.save(ticket);
        recordWaitEstimate(saved);
        log.info("-> Đã chuyển lượt {} từ phòng {} sang phòng {} (Bác sĩ: {})",
                ticket.getTicketNumber(), oldRoomNum, newRoom.getRoomNumber(),
                newDoctor != null ? newDoctor.getFullName() : "Chưa có");

        broadcastQueueEvent("TICKET_TRANSFERRED", saved, "Chuyển số " + saved.getTicketNumber() + " sang phòng " + newRoom.getRoomNumber());
        if (oldRoom != null) {
            notifyApproachingTurns(saved.getTicketDate(), oldRoom.getId());
        }
        notifyApproachingTurns(saved.getTicketDate(), newRoom.getId());
        return mapToResponse(saved);
    }

    @Transactional
    public QueueTicketResponse cancelTicket(Long ticketId, String reason) {
        QueueTicket ticket = queueTicketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Vé khám", "id", ticketId));
        accessGuard.assertDoctorWorksInRoom(ticket.getExaminationRoom());

        if (!"WAITING".equals(ticket.getStatus()) && !"CALLED".equals(ticket.getStatus())
                && !"SKIPPED".equals(ticket.getStatus())) {
            throw new BadRequestException("Chỉ huỷ được vé ở trạng thái Chờ, Đang gọi hoặc Nhỡ lượt (trạng thái hiện tại: " + ticket.getStatus() + ")");
        }

        ticket.setStatus("CANCELLED");
        String effectiveReason = (reason != null && !reason.trim().isEmpty()) ? reason.trim() : "Người bệnh xin hủy";
        String cancelNote = String.format("[Đã hủy: %s]", effectiveReason);
        ticket.setNotes(ticket.getNotes() != null ? ticket.getNotes() + " " + cancelNote : cancelNote);

        // Đồng bộ hủy lịch hẹn đi kèm và trả lại chỗ cho ca khám
        Appointment appointment = ticket.getAppointment();
        if (appointment != null && !"CANCELLED".equals(appointment.getStatus())
                && !"COMPLETED".equals(appointment.getStatus())) {
            appointment.setStatus("CANCELLED");
            appointment.setCancellationReason("Huỷ vé hàng đợi: " + effectiveReason);
            appointmentRepository.save(appointment);

            if (appointment.getWorkSchedule() != null) {
                workScheduleService.releaseSlot(appointment.getWorkSchedule().getId());
            }
        }
        // Vé vãng lai: trả lại chỗ đã chiếm trên ca trực
        if (ticket.getSlotSchedule() != null) {
            workScheduleService.releaseSlot(ticket.getSlotSchedule().getId());
            ticket.setSlotSchedule(null);
        }

        QueueTicket saved = queueTicketRepository.save(ticket);
        log.info("-> Đã hủy lượt khám: {} (Lý do: {})", ticket.getTicketNumber(), reason);

        broadcastQueueEvent("TICKET_CANCELLED", saved, "Đã hủy lượt số " + saved.getTicketNumber());
        if (saved.getExaminationRoom() != null) {
            notifyApproachingTurns(saved.getTicketDate(), saved.getExaminationRoom().getId());
        }
        return mapToResponse(saved);
    }

    public List<QueueTicketResponse> getRecentTicketsToday() {
        LocalDate today = BusinessDay.today();
        // Mỗi phòng chỉ dự đoán một lần cho cả danh sách
        Map<Long, WaitTimeEstimator.RoomForecast> forecasts = new HashMap<>();
        // Vé cấp sau có id lớn hơn: sắp theo id đúng thứ tự cấp kể cả khi ca Đêm qua nửa đêm
        return queueTicketRepository.findTop20ByTicketDateOrderByIdDesc(today)
                .stream()
                .map(t -> mapToResponse(t, liveForecast(t, forecasts)))
                .collect(Collectors.toList());
    }

    public List<PatientLookupResponse> searchPatients(String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return List.of();
        }
        String kw = keyword.trim();
        List<Patient> patients = patientRepository.searchPatients(kw);
        return patients.stream()
                .map(p -> PatientLookupResponse.builder()
                        .id(p.getId())
                        .fullName(p.getFullName())
                        .phoneNumber(p.getPhoneNumber())
                        .dateOfBirth(p.getDateOfBirth())
                        .gender(p.getGender())
                        .nationalId(p.getNationalId())
                        .address(p.getAddress())
                        .bloodGroup(p.getBloodGroup())
                        .allergies(p.getAllergies())
                        .emergencyContactName(p.getEmergencyContactName())
                        .emergencyContactPhone(p.getEmergencyContactPhone())
                        .build())
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public QueueTicketResponse getTicketById(Long ticketId) {
        QueueTicket ticket = queueTicketRepository.findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Vé khám", "id", ticketId));

        return mapToResponse(ticket, liveForecast(ticket, new HashMap<>()));
    }

    @Transactional(readOnly = true)
    public RoomQueueOverviewResponse getRoomQueueOverview(Long roomId) {
        LocalDate today = LocalDate.now();
        ExaminationRoom room = examinationRoomRepository.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Phòng khám", "id", roomId));

        // Tìm bác sĩ đang trực tại phòng
        Doctor doctor = findOnDutySchedule(roomId, today, LocalTime.now()).map(WorkSchedule::getDoctor).orElse(null);

        return buildRoomOverview(room, doctor);
    }

    /**
     * Dựng tổng quan hàng đợi của một phòng: lấy toàn bộ vé hôm nay của phòng bằng 1 truy vấn
     * rồi chia theo trạng thái trong bộ nhớ.
     */
    private RoomQueueOverviewResponse buildRoomOverview(ExaminationRoom room, Doctor doctor) {
        List<QueueTicket> allTickets = queueTicketRepository
                .findRoomQueue(BusinessDay.today(), room.getId());

        QueueTicket examining = allTickets.stream()
                .filter(t -> "IN_PROGRESS".equals(t.getStatus()))
                .findFirst().orElse(null);

        QueueTicket called = allTickets.stream()
                .filter(t -> "CALLED".equals(t.getStatus()))
                .findFirst().orElse(null);

        WaitTimeEstimator.RoomForecast forecast = waitTimeEstimator.forecastRoom(room.getId());
        List<QueueTicketResponse> waiting = allTickets.stream()
                .filter(t -> "WAITING".equals(t.getStatus()))
                .map(t -> mapToResponse(t, forecast))
                .collect(Collectors.toList());

        List<QueueTicketResponse> resultsReady = allTickets.stream()
                .filter(t -> "RESULTS_READY".equals(t.getStatus()))
                .map(this::mapToResponse)
                .collect(Collectors.toList());

        List<QueueTicketResponse> waitingForResults = allTickets.stream()
                .filter(t -> "WAITING_FOR_RESULTS".equals(t.getStatus()))
                .map(this::mapToResponse)
                .collect(Collectors.toList());

        List<QueueTicketResponse> skipped = allTickets.stream()
                .filter(t -> "SKIPPED".equals(t.getStatus()))
                .map(this::mapToResponse)
                .collect(Collectors.toList());

        List<QueueTicketResponse> completed = allTickets.stream()
                .filter(t -> "COMPLETED".equals(t.getStatus()))
                .map(this::mapToResponse)
                .collect(Collectors.toList());

        return RoomQueueOverviewResponse.builder()
                .examinationRoomId(room.getId())
                .roomNumber(room.getRoomNumber())
                .roomName(room.getRoomName())
                .floor(room.getFloor())
                .doctorId(doctor != null ? doctor.getId() : null)
                .doctorName(doctor != null ? doctor.getFullName() : null)
                .specialtyName(doctor != null && doctor.getSpecialty() != null ? doctor.getSpecialty().getName() : null)
                .currentExaminingTicket(examining != null ? mapToResponse(examining) : null)
                .currentCalledTicket(called != null ? mapToResponse(called) : null)
                .waitingTickets(waiting)
                .resultsReadyTickets(resultsReady)
                .waitingForResultsTickets(waitingForResults)
                .skippedTickets(skipped)
                .completedTickets(completed)
                .totalWaitingCount(waiting.size() + resultsReady.size())
                .totalExaminedCount(completed.size())
                .estimatedWaitMinutes(forecast.newcomerWaitMinutes())
                .build();
    }

    @Transactional(readOnly = true)
    public RoomQueueOverviewResponse getMyRoomQueueOverview() {
        Doctor doctor = getCurrentDoctor();
        LocalDate today = LocalDate.now();
        LocalTime now = LocalTime.now();

        List<WorkSchedule> todaySchedules = workScheduleService.getActiveDoctorSchedulesToday(doctor.getId());
        if (todaySchedules.isEmpty()) {
            throw new BadRequestException("Hôm nay bạn không có ca trực nào tại phòng khám");
        }

        // Ca đang diễn ra / sắp tới gần nhất; nếu các ca đã hết giờ thì lấy ca cuối để bác sĩ khám nốt bệnh nhân còn lại
        WorkSchedule schedule = todaySchedules.stream()
                .filter(ws -> ws.getEndTime() == null || ws.getEndTime().isAfter(now))
                .findFirst()
                .orElse(todaySchedules.get(todaySchedules.size() - 1));

        // Đã biết phòng và bác sĩ từ ca trực, không cần tra lại phòng / ca trực của phòng
        return buildRoomOverview(schedule.getExaminationRoom(), doctor);
    }

    @Transactional(readOnly = true)
    public List<ClinicDisplayBoardResponse> getClinicDisplayBoard() {
        LocalDate today = LocalDate.now();
        LocalDate queueDay = BusinessDay.today();
        List<ExaminationRoom> rooms = examinationRoomRepository.findExamRooms();
        List<ClinicDisplayBoardResponse> displayList = new ArrayList<>();

        for (ExaminationRoom room : rooms) {
            List<QueueTicket> tickets = queueTicketRepository
                    .findRoomQueue(queueDay, room.getId());

            QueueTicket examining = tickets.stream()
                    .filter(t -> "IN_PROGRESS".equals(t.getStatus()))
                    .findFirst().orElse(null);

            QueueTicket called = tickets.stream()
                    .filter(t -> "CALLED".equals(t.getStatus()))
                    .findFirst().orElse(null);

            List<String> upcoming = tickets.stream()
                    .filter(t -> "WAITING".equals(t.getStatus()))
                    .limit(4)
                    .map(QueueTicket::getTicketNumber)
                    .collect(Collectors.toList());

            long waitingCount = tickets.stream().filter(t -> "WAITING".equals(t.getStatus())).count();

            Doctor doc = null;
            doc = findOnDutySchedule(room.getId(), today, LocalTime.now()).map(WorkSchedule::getDoctor).orElse(null);

            displayList.add(ClinicDisplayBoardResponse.builder()
                    .roomId(room.getId())
                    .roomNumber(room.getRoomNumber())
                    .roomName(room.getRoomName())
                    .floor(room.getFloor())
                    .doctorName(doc != null ? doc.getFullName() : "Đang cập nhật")
                    .specialtyName(doc != null && doc.getSpecialty() != null ? doc.getSpecialty().getName() : "")
                    .currentExaminingTicketNumber(examining != null ? examining.getTicketNumber() : "--")
                    .currentExaminingPatientName(examining != null ? maskName(examining.getPatientName()) : "")
                    .currentCalledTicketNumber(called != null ? called.getTicketNumber() : "--")
                    .currentCalledPatientName(called != null ? maskName(called.getPatientName()) : "")
                    .upcomingTicketNumbers(upcoming)
                    .waitingCount((int) waitingCount)
                    .build());
        }

        return displayList;
    }

    @Transactional(readOnly = true)
    public MyTicketStatusResponse getMyTicketStatus(String ticketNumber) {
        LocalDate today = BusinessDay.today();
        QueueTicket ticket = queueTicketRepository.findByTicketNumberAndTicketDate(ticketNumber.trim().toUpperCase(), today)
                .orElseThrow(() -> new ResourceNotFoundException("Vé khám", "mã số", ticketNumber));

        ExaminationRoom room = ticket.getExaminationRoom();
        Doctor doc = ticket.getDoctor();

        int aheadCount = 0;
        int position = 0;
        int waitMinutes = 0;
        LocalTime expectedCallTime = null;

        if ("WAITING".equals(ticket.getStatus()) && room != null) {
            Optional<WaitTimeEstimator.TicketForecast> forecast =
                    waitTimeEstimator.forecastRoom(room.getId()).forTicket(ticket);
            if (forecast.isPresent()) {
                aheadCount = forecast.get().aheadCount();
                position = forecast.get().position();
                waitMinutes = forecast.get().waitMinutes();
                expectedCallTime = forecast.get().expectedCallTime();
            }
        }

        return MyTicketStatusResponse.builder()
                .ticketNumber(ticket.getTicketNumber())
                .ticketDate(ticket.getTicketDate())
                .patientName(canSeeFullName(ticket) ? ticket.getPatientName() : maskName(ticket.getPatientName()))
                .status(ticket.getStatus())
                .priorityScore(ticket.getPriorityScore())
                .roomId(room != null ? room.getId() : null)
                .roomNumber(room != null ? room.getRoomNumber() : null)
                .roomName(room != null ? room.getRoomName() : null)
                .floor(room != null ? room.getFloor() : null)
                .doctorName(doc != null ? doc.getFullName() : null)
                .specialtyName(doc != null && doc.getSpecialty() != null ? doc.getSpecialty().getName() : null)
                .checkInTime(ticket.getCheckInTime())
                .callTime(ticket.getCallTime())
                .positionInQueue(position)
                .waitingAheadCount(aheadCount)
                .estimatedWaitingMinutes(waitMinutes)
                .expectedCallTime(expectedCallTime)
                .build();
    }

    @Transactional(readOnly = true)
    public MyTicketStatusResponse getMyActiveTicket() {
        LocalDate today = BusinessDay.today();
        List<QueueTicket> tickets = new ArrayList<>();

        // 1. Kiểm tra từ SecurityContext nếu người dùng đã đăng nhập
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName())) {
                String username = auth.getName();
                tickets.addAll(queueTicketRepository.findTodayTicketsByUsername(today, username));
                if (tickets.isEmpty()) {
                    User user = userRepository.findByUsername(username).orElse(null);
                    if (user != null && user.getPhoneNumber() != null && !user.getPhoneNumber().trim().isEmpty()) {
                        tickets.addAll(queueTicketRepository.findTodayTicketsByPhone(today, user.getPhoneNumber().trim()));
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Lỗi khi kiểm tra Authentication trong getMyActiveTicket: {}", e.getMessage());
        }

        // Người chưa đăng nhập không được tra phiếu theo SĐT tuỳ ý: chỉ tra bằng số vé (tên đã che)
        if (tickets.isEmpty()) {
            return null;
        }

        // Ưu tiên vé đang hoạt động (WAITING, CALLED, IN_PROGRESS)
        QueueTicket target = tickets.stream()
                .filter(t -> !"COMPLETED".equals(t.getStatus()) && !"CANCELLED".equals(t.getStatus()))
                .findFirst()
                .orElse(tickets.get(0));

        return getMyTicketStatus(target.getTicketNumber());
    }

    /**
     * Ca trực của phòng tại thời điểm {@code time}: ưu tiên ca đang diễn ra,
     * nếu chưa tới ca nào thì lấy ca sắp tới gần nhất. Bỏ qua ca đã huỷ hoặc đã kết thúc.
     */
    private Optional<WorkSchedule> findOnDutySchedule(Long roomId, LocalDate date, LocalTime time) {
        return workScheduleService.findOnDutySchedule(roomId, date, time);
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

    /**
     * Chỉ bác sĩ có ca trực hôm nay tại phòng mới được gọi số / khám cho phòng đó,
     * tránh việc bác sĩ khác (hoặc chọn nhầm phòng) gọi bệnh nhân của phòng khác.
     */
    private void assertCurrentDoctorOnDutyInRoom(Long roomId) {
        Doctor doctor = getCurrentDoctor();
        boolean onDuty = workScheduleService.isDoctorOnDutyInRoom(doctor.getId(), roomId, LocalDate.now());
        if (!onDuty) {
            throw new BadRequestException("Bạn không có ca trực hôm nay tại phòng khám này");
        }
    }

    // Mỗi phòng chỉ mời một bệnh nhân tại một thời điểm, tránh TV gọi chồng số
    private void assertNoTicketBeingCalled(Long roomId, LocalDate date) {
        queueTicketRepository.findRoomQueueByStatus(date, roomId, "CALLED")
                .stream().findFirst()
                .ifPresent(called -> {
                    throw new BadRequestException("Số " + called.getTicketNumber()
                            + " đang được mời vào phòng, vui lòng cho vào khám hoặc đánh dấu vắng mặt trước");
                });
    }

    // Số thứ tự tiếp theo = số lớn nhất đã cấp trong ngày của phòng + 1.
    // Không dùng "đếm số vé + 1" vì vé đã chuyển sang phòng khác vẫn giữ số cũ, đếm lại sẽ sinh trùng.
    private String nextTicketNumber(ExaminationRoom room, LocalDate date) {
        String roomCode = room.getRoomNumber().replace(".", "").replace(" ", "").toUpperCase();
        String prefix = roomCode + "-";
        int maxSequence = queueTicketRepository.findTicketNumbersByDateAndPrefix(date, prefix).stream()
                .map(number -> number.substring(prefix.length()))
                .filter(suffix -> suffix.matches("\\d+"))
                .mapToInt(Integer::parseInt)
                .max()
                .orElse(0);
        return String.format("%s%03d", prefix, maxSequence + 1);
    }

    /**
     * Quét đầu hàng đợi WAITING của phòng: vé nào còn <= TURN_REMINDER_AHEAD_THRESHOLD người phía trước,
     * bệnh nhân có email và chưa được báo thì đánh dấu và phát sự kiện gửi email "sắp đến lượt".
     * Email được gửi sau khi transaction commit (xem EmailEventListener).
     */
    void notifyApproachingTurns(LocalDate ticketDate, Long roomId) {
        if (ticketDate == null || roomId == null) return;

        List<QueueTicket> waiting = queueTicketRepository.findRoomQueueByStatus(ticketDate, roomId, "WAITING").stream()
                .filter(t -> "WAITING".equals(t.getStatus()))
                .toList();

        int limit = Math.min(waiting.size(), TURN_REMINDER_AHEAD_THRESHOLD + 1);
        // Chỉ dự báo khi thật sự có vé cần báo (tránh truy vấn thừa mỗi lần hàng đợi thay đổi)
        WaitTimeEstimator.RoomForecast forecast = null;
        for (int aheadCount = 0; aheadCount < limit; aheadCount++) {
            QueueTicket ticket = waiting.get(aheadCount);
            if (Boolean.TRUE.equals(ticket.getTurnReminderSent())) continue;

            Patient patient = ticket.getPatient();
            String email = (patient != null && patient.getUser() != null) ? patient.getUser().getEmail() : null;
            if (email == null || email.isBlank()) continue;

            ticket.setTurnReminderSent(true);
            queueTicketRepository.save(ticket);

            if (forecast == null) {
                forecast = waitTimeEstimator.forecastRoom(roomId);
            }
            Optional<WaitTimeEstimator.TicketForecast> ticketForecast =
                    forecast != null ? forecast.forTicket(ticket) : Optional.empty();

            ExaminationRoom room = ticket.getExaminationRoom();
            Doctor doc = ticket.getDoctor();
            eventPublisher.publishEvent(QueueTurnApproachingEvent.builder()
                    .ticketId(ticket.getId())
                    .toEmail(email.trim())
                    .patientName(ticket.getPatientName() != null ? ticket.getPatientName() : patient.getFullName())
                    .ticketNumber(ticket.getTicketNumber())
                    .roomNumber(room != null ? room.getRoomNumber() : null)
                    .roomName(room != null ? room.getRoomName() : null)
                    .floor(room != null ? room.getFloor() : null)
                    .doctorName(doc != null ? doc.getFullName() : null)
                    .aheadCount(aheadCount)
                    .estimatedWaitMinutes(ticketForecast.map(WaitTimeEstimator.TicketForecast::waitMinutes).orElse(null))
                    .expectedCallTime(ticketForecast.map(WaitTimeEstimator.TicketForecast::expectedCallTime).orElse(null))
                    .build());
            log.info("-> Đã lên lịch email báo sắp đến lượt cho vé {} (còn {} người phía trước)",
                    ticket.getTicketNumber(), aheadCount);
        }
    }

    // Gửi sự kiện sau khi commit tới kênh toàn phòng khám (TV sảnh chờ) và kênh của phòng (bác sĩ, lễ tân);
    // tên bệnh nhân đã được che vì các kênh này công khai
    private void broadcastQueueEvent(String eventType, QueueTicket ticket, String message) {
        RealtimeBroadcast.ticketEvent(messagingTemplate, eventType, ticket, message);
    }

    // Nhân viên y tế và chính chủ phiếu (bệnh nhân đã đăng nhập) thấy đủ họ tên; người khác chỉ thấy tên đã che
    private boolean canSeeFullName(QueueTicket ticket) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            return false;
        }
        boolean medicalStaff = auth.getAuthorities().stream().map(a -> a.getAuthority())
                .anyMatch(r -> r.equals("ROLE_ADMIN") || r.equals("ROLE_STAFF") || r.equals("ROLE_DOCTOR") || r.equals("ROLE_LAB_TECH"));
        if (medicalStaff) {
            return true;
        }
        Patient owner = ticket.getPatient();
        return owner != null && owner.getUser() != null && auth.getName().equals(owner.getUser().getUsername());
    }

    // Ẩn tên đệm để bảo mật thông tin trên TV công cộng: "Nguyễn Văn Hùng" -> "Nguyễn V. Hùng"
    private String maskName(String name) {
        return RealtimeBroadcast.maskName(name);
    }

    /**
     * Lưu dự đoán thời gian chờ hiện tại của vé (lúc lấy số, chuyển phòng, đưa lại hàng đợi, chuyển cấp cứu).
     * Mốc thời gian đo thời gian chờ thực tế cũng được đặt lại về lúc này.
     */
    private void recordWaitEstimate(QueueTicket ticket) {
        if (!"WAITING".equals(ticket.getStatus()) || ticket.getExaminationRoom() == null) return;
        waitTimeEstimator.forecastRoom(ticket.getExaminationRoom().getId()).forTicket(ticket).ifPresent(f -> {
            ticket.setEstimatedWaitingMinutes(f.waitMinutes());
            ticket.setBaselineWaitingMinutes(f.baselineMinutes());
            ticket.setEstimatedAt(LocalTime.now());
            ticket.setActualWaitingMinutes(null);
        });
    }

    // Thời gian chờ thực tế: từ lúc đưa ra dự đoán tới lúc được gọi
    private static void recordActualWait(QueueTicket ticket, LocalTime callTime) {
        LocalTime from = ticket.getEstimatedAt() != null ? ticket.getEstimatedAt() : ticket.getCheckInTime();
        if (from != null) {
            // Ca Đêm: lấy số 23:50, được gọi 00:10 vẫn tính đúng 20 phút
            ticket.setActualWaitingMinutes((int) BusinessDay.minutesBetween(from, callTime));
        }
    }

    // Dự đoán của phòng chứa vé (chỉ cần cho vé đang chờ), dùng lại trong cùng một danh sách
    private WaitTimeEstimator.RoomForecast liveForecast(QueueTicket ticket,
                                                        Map<Long, WaitTimeEstimator.RoomForecast> cache) {
        if (!"WAITING".equals(ticket.getStatus()) || ticket.getExaminationRoom() == null
                || !BusinessDay.today().equals(ticket.getTicketDate())) {
            return null;
        }
        return cache.computeIfAbsent(ticket.getExaminationRoom().getId(), waitTimeEstimator::forecastRoom);
    }

    private QueueTicketResponse mapToResponse(QueueTicket ticket) {
        return mapToResponse(ticket, null);
    }

    /** Với vé đang chờ và có dự đoán của phòng: trả về số phút chờ còn lại tính tại thời điểm hiện tại. */
    private QueueTicketResponse mapToResponse(QueueTicket ticket, WaitTimeEstimator.RoomForecast forecast) {
        ExaminationRoom room = ticket.getExaminationRoom();
        Doctor doc = ticket.getDoctor();
        Optional<WaitTimeEstimator.TicketForecast> live = forecast != null ? forecast.forTicket(ticket) : Optional.empty();

        return QueueTicketResponse.builder()
                .id(ticket.getId())
                .patientId(ticket.getPatient() != null ? ticket.getPatient().getId() : null)
                .ticketNumber(ticket.getTicketNumber())
                .ticketDate(ticket.getTicketDate())
                .patientName(ticket.getPatientName())
                .patientPhone(ticket.getPatientPhone())
                .patientYearOfBirth(ticket.getPatientYearOfBirth() != null ? ticket.getPatientYearOfBirth() : (ticket.getPatientDob() != null ? ticket.getPatientDob().getYear() : null))
                .patientDob(ticket.getPatientDob() != null ? ticket.getPatientDob() : (ticket.getPatient() != null ? ticket.getPatient().getDateOfBirth() : null))
                .patientGender(ticket.getPatientGender() != null ? ticket.getPatientGender() : (ticket.getPatient() != null ? ticket.getPatient().getGender() : "Chưa rõ"))
                .isEmergency(ticket.getIsEmergency())
                .hasAppointment(ticket.getHasAppointment())
                .priorityScore(ticket.getPriorityScore())
                .status(ticket.getStatus())
                .checkInTime(ticket.getCheckInTime())
                .callTime(ticket.getCallTime())
                .startTime(ticket.getStartTime())
                .endTime(ticket.getEndTime())
                .estimatedWaitingMinutes(live.map(WaitTimeEstimator.TicketForecast::waitMinutes)
                        .orElse(ticket.getEstimatedWaitingMinutes()))
                .expectedCallTime(live.map(WaitTimeEstimator.TicketForecast::expectedCallTime).orElse(null))
                .initialEstimatedWaitingMinutes(ticket.getEstimatedWaitingMinutes())
                .actualWaitingMinutes(ticket.getActualWaitingMinutes())
                .notes(ticket.getNotes())
                .examinationRoomId(room != null ? room.getId() : null)
                .roomNumber(room != null ? room.getRoomNumber() : null)
                .roomName(room != null ? room.getRoomName() : null)
                .doctorId(doc != null ? doc.getId() : null)
                .doctorName(doc != null ? doc.getFullName() : null)
                .specialtyName(doc != null && doc.getSpecialty() != null ? doc.getSpecialty().getName() : null)
                .build();
    }
}

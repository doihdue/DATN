package com.demo.be.service;

import com.demo.be.realtime.RealtimeBroadcast;
import com.demo.be.dto.request.CreateMedicalRecordRequest;
import com.demo.be.dto.request.PrescriptionItemRequest;
import com.demo.be.dto.response.MedicalRecordResponse;
import com.demo.be.dto.response.PatientMedicalHistoryResponse;
import com.demo.be.email.event.MedicalRecordCompletedEvent;
import com.demo.be.exception.AppException;
import com.demo.be.exception.BadRequestException;
import com.demo.be.exception.ResourceNotFoundException;
import com.demo.be.model.*;
import com.demo.be.repository.*;
import com.demo.be.security.AccessGuard;
import com.demo.be.service.PdfExportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class MedicalRecordService {

    private final MedicalRecordRepository medicalRecordRepository;
    private final PatientRepository patientRepository;
    private final DoctorRepository doctorRepository;
    private final UserRepository userRepository;
    private final QueueTicketRepository queueTicketRepository;
    private final MedicineRepository medicineRepository;
    private final LabOrderRepository labOrderRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final PdfExportService pdfExportService;
    private final ApplicationEventPublisher eventPublisher;
    private final AccessGuard accessGuard;

    @Transactional
    public MedicalRecordResponse createMedicalRecord(CreateMedicalRecordRequest request) {
        log.info("Bác sĩ đang lưu/hoàn tất hồ sơ bệnh án cho bệnh nhân ID: {}", request.getPatientId());

        // 1. Xác định Bác sĩ phụ trách: bác sĩ đăng nhập lưu hồ sơ thì luôn là chính họ, không tin doctorId gửi lên
        Doctor doctor = accessGuard.currentDoctor().orElseGet(() -> resolveDoctor(request.getDoctorId()));

        // 2. Xác định Vé khám (nếu từ luồng hàng đợi)
        QueueTicket queueTicket = null;
        Patient patient = null;

        if (request.getQueueTicketId() != null) {
            queueTicket = queueTicketRepository.findById(request.getQueueTicketId())
                    .orElseThrow(() -> new ResourceNotFoundException("Phiếu khám hàng đợi", "id", request.getQueueTicketId()));
            // Bác sĩ chỉ lưu hồ sơ cho vé thuộc phòng mình trực hôm nay
            accessGuard.assertDoctorWorksInRoom(queueTicket.getExaminationRoom());
            // Giữ đúng thứ tự hàng đợi: bệnh nhân phải được gọi vào khám (gọi số) rồi mới lưu / hoàn tất bệnh án
            assertTicketCalledIn(queueTicket, "lưu bệnh án");

            // Ưu tiên tuyệt đối lấy bệnh nhân liên kết với vé khám đang phục vụ
            if (queueTicket.getPatient() != null) {
                patient = queueTicket.getPatient();
            }

            // Nếu bác sĩ chưa được gán, lấy từ vé khám
            if (doctor == null && queueTicket.getDoctor() != null) {
                doctor = queueTicket.getDoctor();
            }
        }

        // Kiểm tra hồ sơ gửi lên thuộc đúng vé trước khi thay đổi bất kỳ dữ liệu nào
        MedicalRecord requestedRecord = null;
        if (request.getRecordId() != null) {
            requestedRecord = medicalRecordRepository.findById(request.getRecordId()).orElse(null);
            assertRecordMatchesTicket(requestedRecord, queueTicket);
        }

        if (patient == null && request.getPatientId() != null) {
            patient = patientRepository.findById(request.getPatientId()).orElse(null);
        }

        if (patient == null && queueTicket != null && queueTicket.getPatientName() != null && !queueTicket.getPatientName().isBlank()) {
            patient = Patient.builder()
                    .fullName(queueTicket.getPatientName().trim())
                    .emergencyContactPhone(queueTicket.getPatientPhone())
                    .dateOfBirth(queueTicket.getPatientDob())
                    .gender("Chưa rõ")
                    .build();
            patient = patientRepository.save(patient);
            queueTicket.setPatient(patient);
        }

        if (patient == null) {
            throw new ResourceNotFoundException("Bệnh nhân", "id", request.getPatientId() != null ? request.getPatientId() : 0);
        }

        // Chặn hoàn tất khám nếu bệnh án vẫn còn chỉ định xét nghiệm chưa có kết quả
        MedicalRecord checkRecord = requestedRecord;
        if (checkRecord == null && queueTicket != null) {
            checkRecord = medicalRecordRepository.findByQueueTicketId(queueTicket.getId()).orElse(null);
        }
        if (queueTicket != null && checkRecord != null && checkRecord.getId() != null) {
            List<LabOrder> pendingOrders = labOrderRepository.findByMedicalRecordId(checkRecord.getId()).stream()
                    .filter(o -> "PENDING".equals(o.getStatus()) || "PROCESSING".equals(o.getStatus()))
                    .collect(Collectors.toList());
            if (!pendingOrders.isEmpty()) {
                String names = pendingOrders.stream()
                        .map(o -> o.getLabService() != null ? o.getLabService().getServiceName() : "Xét nghiệm")
                        .collect(Collectors.joining(", "));
                throw new BadRequestException("Còn " + pendingOrders.size() + " chỉ định chưa có kết quả: "
                        + names + ". Hãy chờ kết quả hoặc huỷ chỉ định trước khi hoàn tất.");
            }
        }

        if (queueTicket != null) {
            // Hoàn thành lượt khám cho vé số (lưu 1 lần, kể cả khi vừa gắn bệnh nhân mới)
            queueTicket.setStatus("COMPLETED");
            if (queueTicket.getEndTime() == null) {
                queueTicket.setEndTime(LocalTime.now());
            }
            // Đồng bộ trạng thái lịch hẹn online (nếu vé được cấp từ lịch hẹn)
            if (queueTicket.getAppointment() != null) {
                queueTicket.getAppointment().setStatus("COMPLETED");
            }
            queueTicketRepository.save(queueTicket);

            // Thông báo thời gian thực tới bảng TV và các màn hình điều phối (gửi sau khi commit)
            RealtimeBroadcast.send(messagingTemplate, RealtimeBroadcast.LEGACY_QUEUE_TOPIC, "TICKET_COMPLETED");
            RealtimeBroadcast.ticketEvent(messagingTemplate, "TICKET_COMPLETED", queueTicket, "Hoàn tất khám");
        }

        // 3. Khởi tạo hoặc Cập nhật Hồ sơ bệnh án (hỗ trợ Pha 2 hoàn tất ca khám)
        MedicalRecord record = requestedRecord;
        if (record == null && queueTicket != null) {
            record = medicalRecordRepository.findByQueueTicketId(queueTicket.getId()).orElse(null);
        }

        if (record == null) {
            record = MedicalRecord.builder()
                    .patient(patient)
                    .doctor(doctor)
                    .queueTicket(queueTicket)
                    .build();
        }

        if (doctor != null && record.getDoctor() == null) record.setDoctor(doctor);
        if (patient != null && record.getPatient() == null) record.setPatient(patient);
        if (queueTicket != null && record.getQueueTicket() == null) record.setQueueTicket(queueTicket);

        record.setBloodPressure(request.getBloodPressure());
        record.setHeartRate(request.getHeartRate());
        record.setTemperature(request.getTemperature());
        record.setWeight(request.getWeight());
        record.setHeight(request.getHeight());
        record.setVitalSigns(request.getVitalSigns());
        record.setSymptoms(request.getSymptoms());
        record.setPreliminaryDiagnosis(request.getPreliminaryDiagnosis());
        record.setFinalDiagnosis(request.getFinalDiagnosis());
        record.setIcd10Code(request.getIcd10Code());
        record.setNotes(request.getNotes());
        record.setRevisitDate(request.getRevisitDate());
        record.setRevisitNotes(request.getRevisitNotes());

        // 4. Xử lý Kê đơn thuốc (Extend Use Case)
        if (request.getPrescriptionItems() != null && !request.getPrescriptionItems().isEmpty()) {
            Prescription prescription = record.getPrescription();
            if (prescription == null) {
                prescription = Prescription.builder()
                        .medicalRecord(record)
                        .doctorAdvice(request.getPrescriptionAdvice())
                        .items(new ArrayList<>())
                        .build();
            } else {
                prescription.setDoctorAdvice(request.getPrescriptionAdvice());
                prescription.getItems().clear();
            }

            // Lấy toàn bộ thuốc trong đơn bằng 1 truy vấn thay vì truy vấn từng thuốc
            Set<Long> medicineIds = request.getPrescriptionItems().stream()
                    .map(PrescriptionItemRequest::getMedicineId)
                    .collect(Collectors.toSet());
            Map<Long, Medicine> medicines = medicineRepository.findAllById(medicineIds).stream()
                    .collect(Collectors.toMap(Medicine::getId, Function.identity()));

            for (PrescriptionItemRequest itemReq : request.getPrescriptionItems()) {
                Medicine medicine = medicines.get(itemReq.getMedicineId());
                if (medicine == null) {
                    throw new ResourceNotFoundException("Thuốc", "id", itemReq.getMedicineId());
                }

                PrescriptionItem item = PrescriptionItem.builder()
                        .prescription(prescription)
                        .medicine(medicine)
                        .quantity(itemReq.getQuantity())
                        .dosage(itemReq.getDosage() != null ? itemReq.getDosage() : medicine.getDefaultUsageInstructions())
                        .route(itemReq.getRoute() != null ? itemReq.getRoute() : "Đường uống")
                        .daysSupply(itemReq.getDaysSupply() != null ? itemReq.getDaysSupply() : 5)
                        .instructions(itemReq.getInstructions())
                        .build();

                prescription.getItems().add(item);
            }

            record.setPrescription(prescription);
        }

        // Không gán lại danh sách labOrders (orphanRemoval): hồ sơ đang được quản lý nên chỉ định tự nạp khi tạo response
        MedicalRecord saved = medicalRecordRepository.save(record);

        log.info("-> Đã lưu thành công hồ sơ bệnh án ID: {} kèm đơn thuốc {}",
                saved.getId(),
                saved.getPrescription() != null ? "có " + saved.getPrescription().getItems().size() + " loại thuốc" : "không kê đơn");

        // Bắn sự kiện gửi mail (PDF sẽ được sinh sau khi transaction commit để tránh lỗi PDF làm rollback bệnh án)
        eventPublisher.publishEvent(new MedicalRecordCompletedEvent(saved, null));

        return MedicalRecordResponse.fromEntity(saved);
    }

    // recordId gửi lên phải là hồ sơ của chính vé đang khám (không ghi đè hồ sơ của bệnh nhân / phòng khác)
    private void assertRecordMatchesTicket(MedicalRecord record, QueueTicket queueTicket) {
        if (record == null) {
            return;
        }
        QueueTicket recordTicket = record.getQueueTicket();
        if (queueTicket != null) {
            if (recordTicket != null && !recordTicket.getId().equals(queueTicket.getId())) {
                throw new BadRequestException("Hồ sơ bệnh án không thuộc vé khám đang xử lý");
            }
        } else if (recordTicket != null) {
            accessGuard.assertDoctorWorksInRoom(recordTicket.getExaminationRoom());
        }
    }

    @Transactional(readOnly = true)
    public MedicalRecordResponse getMedicalRecordById(Long id) {
        MedicalRecord record = medicalRecordRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ bệnh án", "id", id));
        accessGuard.assertCanViewPatientData(record.getPatient());
        List<LabOrder> labOrders = labOrderRepository.findByMedicalRecordIdWithDetails(record.getId());
        record.setLabOrders(labOrders);
        return MedicalRecordResponse.fromEntity(record);
    }

    @Transactional(readOnly = true)
    public MedicalRecordResponse getMedicalRecordByTicketId(Long ticketId) {
        MedicalRecord record = medicalRecordRepository.findByQueueTicketIdWithDetails(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ bệnh án gắn với phiếu", "ticketId", ticketId));
        accessGuard.assertCanViewPatientData(record.getPatient());
        List<LabOrder> labOrders = labOrderRepository.findByMedicalRecordIdWithDetails(record.getId());
        record.setLabOrders(labOrders);
        return MedicalRecordResponse.fromEntity(record);
    }

    // Cùng một thông báo cho "không có vé" và "sai SĐT" để không dò được số vé nào có thật
    static final String PUBLIC_LOOKUP_MISMATCH = "Thông tin tra cứu không khớp. Vui lòng kiểm tra số vé, ngày khám và 4 số cuối số điện thoại.";

    @Transactional(readOnly = true)
    public Long findRecordIdForPublicLookup(String ticketNumber, LocalDate ticketDate, String phoneLast4) {
        String last4 = phoneLast4 == null ? "" : phoneLast4.replaceAll("\\D", "");
        if (last4.length() != 4) {
            throw new BadRequestException("Vui lòng nhập đúng 4 số cuối của số điện thoại");
        }
        QueueTicket ticket = queueTicketRepository.findByTicketNumberAndTicketDate(ticketNumber, ticketDate)
                .orElseThrow(() -> new AppException(PUBLIC_LOOKUP_MISMATCH, HttpStatus.FORBIDDEN));

        String phone = ticket.getPatientPhone();
        if ((phone == null || phone.isBlank()) && ticket.getPatient() != null) {
            phone = ticket.getPatient().getPhoneNumber();
        }
        String digits = phone == null ? "" : phone.replaceAll("\\D", "");
        if (digits.length() < 4 || !digits.endsWith(last4)) {
            throw new AppException(PUBLIC_LOOKUP_MISMATCH, HttpStatus.FORBIDDEN);
        }
        if (!"COMPLETED".equals(ticket.getStatus())) {
            throw new BadRequestException("Ca khám chưa hoàn tất nên chưa có phiếu kết quả");
        }
        return medicalRecordRepository.findByQueueTicketId(ticket.getId())
                .map(MedicalRecord::getId)
                .orElseThrow(() -> new BadRequestException("Ca khám chưa có hồ sơ bệnh án"));
    }

    @Transactional(readOnly = true)
    public PatientMedicalHistoryResponse getPatientMedicalHistory(Long patientId) {
        Patient patient = patientRepository.findById(patientId)
                .orElseThrow(() -> new ResourceNotFoundException("Bệnh nhân", "id", patientId));

        List<MedicalRecord> historyList = medicalRecordRepository.findPatientHistory(patientId);

        List<MedicalRecordResponse> recordResponses = historyList.stream()
                .map(MedicalRecordResponse::fromEntity)
                .collect(Collectors.toList());

        return PatientMedicalHistoryResponse.builder()
                .patientId(patient.getId())
                .patientName(patient.getFullName())
                .dateOfBirth(patient.getDateOfBirth())
                .gender(patient.getGender())
                .phoneNumber(patient.getPhoneNumber())
                .bloodGroup(patient.getBloodGroup())
                .allergies(patient.getAllergies())
                .medicalHistorySummary(patient.getMedicalHistorySummary())
                .totalExaminations(recordResponses.size())
                .records(recordResponses)
                .build();
    }

    @Transactional(readOnly = true)
    public List<MedicalRecordResponse> getRecordsByDoctorId(Long doctorId) {
        accessGuard.assertIsCurrentDoctor(doctorId);
        return medicalRecordRepository.findByDoctorIdOrderByCreatedAtDesc(doctorId).stream()
                .map(MedicalRecordResponse::fromEntity)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<MedicalRecordResponse> getMyDoctorRecords() {
        Doctor doctor = resolveDoctor(null);
        if (doctor == null) {
            throw new ResourceNotFoundException("Không tìm thấy thông tin bác sĩ từ tài khoản hiện tại");
        }
        return getRecordsByDoctorId(doctor.getId());
    }

    private Doctor resolveDoctor(Long requestedDoctorId) {
        if (requestedDoctorId != null) {
            return doctorRepository.findById(requestedDoctorId).orElse(null);
        }

        // Lấy từ context đăng nhập nếu có
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && !auth.getName().equals("anonymousUser")) {
                String username = auth.getName();
                User user = userRepository.findByUsername(username).orElse(null);
                if (user != null && user.getPerson() instanceof Doctor) {
                    return (Doctor) user.getPerson();
                }
            }
        } catch (Exception e) {
            log.debug("Không tìm thấy thông tin bác sĩ từ SecurityContext: {}", e.getMessage());
        }

        // Không đoán bừa bác sĩ (trước đây tải toàn bộ bác sĩ rồi lấy người đầu tiên); để nơi gọi tự xử lý
        return null;
    }

    /**
     * Vé chưa được gọi (đang chờ / nhỡ lượt) hoặc đã huỷ thì không được khám: nếu không, bác sĩ có thể mở thẳng
     * vé của người đứng sau và hoàn tất trước, bỏ qua thứ tự ưu tiên của hàng đợi.
     */
    static void assertTicketCalledIn(QueueTicket ticket, String action) {
        String status = ticket.getStatus();
        if ("WAITING".equals(status) || "SKIPPED".equals(status)) {
            throw new BadRequestException("Bệnh nhân số " + ticket.getTicketNumber() + " chưa được gọi vào khám nên chưa thể "
                    + action + ". Hãy gọi số ở màn Gọi khám bệnh để giữ đúng thứ tự hàng đợi.");
        }
        if ("CANCELLED".equals(status)) {
            throw new BadRequestException("Lượt khám số " + ticket.getTicketNumber() + " đã bị huỷ, không thể " + action);
        }
    }
}

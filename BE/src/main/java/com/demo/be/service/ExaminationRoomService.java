package com.demo.be.service;

import com.demo.be.dto.request.ExaminationRoomRequest;
import com.demo.be.dto.response.ExaminationRoomResponse;
import com.demo.be.exception.BadRequestException;
import com.demo.be.exception.ResourceNotFoundException;
import com.demo.be.model.ExaminationRoom;
import com.demo.be.repository.ExaminationRoomRepository;
import com.demo.be.repository.QueueTicketRepository;
import com.demo.be.repository.StaffShiftRepository;
import com.demo.be.repository.WorkScheduleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

// Quản lý phòng: phòng khám của bác sĩ và phòng cận lâm sàng (xét nghiệm / CĐHA) của KTV
@Service
@RequiredArgsConstructor
@Slf4j
public class ExaminationRoomService {

    public static final String KHAM = "KHAM";

    private final ExaminationRoomRepository examinationRoomRepository;
    private final WorkScheduleRepository workScheduleRepository;
    private final StaffShiftRepository staffShiftRepository;
    private final QueueTicketRepository queueTicketRepository;

    @Transactional(readOnly = true)
    public List<ExaminationRoomResponse> getAllRooms() {
        return examinationRoomRepository.findAllByOrderByRoomNumberAsc().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public ExaminationRoomResponse createRoom(ExaminationRoomRequest request) {
        String number = normalizeNumber(request.getRoomNumber());
        if (examinationRoomRepository.findByRoomNumberIgnoreCase(number).isPresent()) {
            throw new BadRequestException("Số phòng " + number + " đã tồn tại");
        }
        ExaminationRoom saved = examinationRoomRepository.save(ExaminationRoom.builder()
                .roomNumber(number)
                .roomName(trimToNull(request.getRoomName()))
                .floor(request.getFloor())
                .roomType(request.getRoomType())
                .build());
        log.info("-> Đã thêm phòng {} ({})", saved.getRoomNumber(), saved.getRoomType());
        return toResponse(saved);
    }

    @Transactional
    public ExaminationRoomResponse updateRoom(Long id, ExaminationRoomRequest request) {
        ExaminationRoom room = findRoom(id);
        String number = normalizeNumber(request.getRoomNumber());
        examinationRoomRepository.findByRoomNumberIgnoreCase(number)
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw new BadRequestException("Số phòng " + number + " đã tồn tại");
                });
        // Đổi loại phòng khi đã có lịch trực / vé khám sẽ làm lệch dữ liệu (vd lịch bác sĩ nằm trong phòng xét nghiệm)
        if (!typeOf(room).equals(request.getRoomType()) && isInUse(room.getId())) {
            throw new BadRequestException("Phòng " + room.getRoomNumber()
                    + " đã có lịch trực hoặc vé khám nên không đổi được loại phòng");
        }
        room.setRoomNumber(number);
        room.setRoomName(trimToNull(request.getRoomName()));
        room.setFloor(request.getFloor());
        room.setRoomType(request.getRoomType());
        log.info("-> Đã cập nhật phòng ID {}: {} ({})", id, number, room.getRoomType());
        return toResponse(examinationRoomRepository.save(room));
    }

    @Transactional
    public void deleteRoom(Long id) {
        ExaminationRoom room = findRoom(id);
        if (isInUse(id)) {
            throw new BadRequestException("Phòng " + room.getRoomNumber()
                    + " đã có lịch trực hoặc vé khám nên không xoá được, chỉ có thể sửa thông tin");
        }
        examinationRoomRepository.delete(room);
        log.info("-> Đã xoá phòng {}", room.getRoomNumber());
    }

    private boolean isInUse(Long roomId) {
        return workScheduleRepository.existsByExaminationRoomId(roomId)
                || staffShiftRepository.existsByRoomId(roomId)
                || queueTicketRepository.existsByExaminationRoomId(roomId);
    }

    private ExaminationRoom findRoom(Long id) {
        return examinationRoomRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Phòng", "id", id));
    }

    // Dữ liệu cũ chưa có loại phòng được coi là phòng khám
    private static String typeOf(ExaminationRoom room) {
        return room.getRoomType() == null ? KHAM : room.getRoomType();
    }

    private static String normalizeNumber(String number) {
        return number.trim().toUpperCase();
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private ExaminationRoomResponse toResponse(ExaminationRoom room) {
        return ExaminationRoomResponse.builder()
                .id(room.getId())
                .roomNumber(room.getRoomNumber())
                .roomName(room.getRoomName())
                .floor(room.getFloor())
                .roomType(typeOf(room))
                .inUse(isInUse(room.getId()))
                .build();
    }
}

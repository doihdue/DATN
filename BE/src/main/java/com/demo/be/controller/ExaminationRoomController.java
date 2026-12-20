package com.demo.be.controller;

import com.demo.be.dto.request.ExaminationRoomRequest;
import com.demo.be.dto.response.ApiResponse;
import com.demo.be.dto.response.ExaminationRoomResponse;
import com.demo.be.service.ExaminationRoomService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

// Quản lý phòng (Admin): phòng khám, phòng xét nghiệm, phòng chẩn đoán hình ảnh
@RestController
@RequestMapping("/api/admin/rooms")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class ExaminationRoomController {

    private final ExaminationRoomService examinationRoomService;

    @GetMapping
    public ResponseEntity<ApiResponse<List<ExaminationRoomResponse>>> getAllRooms() {
        return ResponseEntity.ok(ApiResponse.success(examinationRoomService.getAllRooms(), "Lấy danh sách phòng thành công"));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<ExaminationRoomResponse>> createRoom(@Valid @RequestBody ExaminationRoomRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(examinationRoomService.createRoom(request), "Thêm phòng thành công"));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<ExaminationRoomResponse>> updateRoom(
            @PathVariable Long id, @Valid @RequestBody ExaminationRoomRequest request) {
        return ResponseEntity.ok(ApiResponse.success(examinationRoomService.updateRoom(id, request), "Cập nhật phòng thành công"));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteRoom(@PathVariable Long id) {
        examinationRoomService.deleteRoom(id);
        return ResponseEntity.ok(ApiResponse.success(null, "Đã xoá phòng"));
    }
}

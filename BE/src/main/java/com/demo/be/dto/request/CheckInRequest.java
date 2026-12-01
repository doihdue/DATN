package com.demo.be.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CheckInRequest {

    private Long patientId; // null nếu là khách vãng lai

    @NotBlank(message = "Họ và tên bệnh nhân không được để trống")
    @Size(max = 100, message = "Họ và tên tối đa 100 ký tự")
    private String patientName;

    @NotBlank(message = "Số điện thoại không được để trống")
    @Size(max = 20, message = "Số điện thoại không hợp lệ")
    private String patientPhone;

    private java.time.LocalDate patientDob; // Ngày tháng năm sinh đầy đủ

    private Integer patientYearOfBirth;

    private String patientGender; // "Nam", "Nữ", "Khác"

    @NotNull(message = "Phòng khám không được để trống")
    private Long examinationRoomId;

    private Long doctorId; // null nếu hệ thống tự chọn theo ca trực của phòng

    private Long appointmentId; // null nếu walk-in

    @Builder.Default
    private Boolean isEmergency = false;

    // Lấy số online cho chính chủ tài khoản bệnh nhân đang đăng nhập: dùng hồ sơ của tài khoản,
    // bỏ qua họ tên / ngày sinh / giới tính gõ trên form
    @Builder.Default
    private Boolean forSelf = false;

    @Size(max = 500, message = "Ghi chú tối đa 500 ký tự")
    private String notes;
}

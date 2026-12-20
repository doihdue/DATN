package com.demo.be.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExaminationRoomRequest {

    @NotBlank(message = "Số phòng không được để trống")
    @Size(max = 50, message = "Số phòng tối đa 50 ký tự")
    private String roomNumber;

    @Size(max = 150, message = "Tên phòng tối đa 150 ký tự")
    private String roomName;

    @Min(value = 0, message = "Tầng không hợp lệ")
    @Max(value = 100, message = "Tầng không hợp lệ")
    private Integer floor;

    // KHAM: phòng khám bác sĩ; XET_NGHIEM / CHAN_DOAN_HINH_ANH: phòng cận lâm sàng của KTV
    @NotBlank(message = "Vui lòng chọn loại phòng")
    @Pattern(regexp = "KHAM|XET_NGHIEM|CHAN_DOAN_HINH_ANH", message = "Loại phòng không hợp lệ")
    private String roomType;
}

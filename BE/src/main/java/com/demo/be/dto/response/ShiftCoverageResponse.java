package com.demo.be.dto.response;

import lombok.*;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** Độ phủ một ca (theo khung ca chuẩn) của một ngày trên toàn phòng khám. */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ShiftCoverageResponse {

    private LocalDate date;
    private String shiftType;   // CA_SÁNG, CA_CHIỀU, CA_TỐI, CA_ĐÊM
    private String shiftLabel;  // Sáng, Chiều, Tối, Đêm
    private LocalTime startTime;
    private LocalTime endTime;  // ca Đêm: 07:00 sáng hôm sau
    // Lúc nào trong ca cũng có ít nhất 1 bác sĩ trực
    private Boolean covered;
    private List<String> doctorNames;
    // Các khoảng chưa có ai trực, ví dụ "07:00–07:30"
    private List<String> gaps;
}

package com.demo.be.schedule;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * "Ngày làm việc" của hàng đợi: bắt đầu lúc 07:00 (giờ giao ca Đêm sang ca Sáng) và kết thúc 07:00 hôm sau.
 * Bệnh nhân lấy số lúc 23:50 và lúc 00:10 cùng thuộc một ngày làm việc, nên không bị mất lượt lúc nửa đêm
 * và số thứ tự không quay lại 001 giữa ca Đêm.
 * <p>
 * Chỉ dùng cho hàng đợi (ngày của vé, đánh số, danh sách chờ). Lịch trực vẫn tính theo ngày lịch thật.
 */
public final class BusinessDay {

    /** Giờ bắt đầu một ngày làm việc. */
    public static final LocalTime START = ShiftTemplate.SANG.start();

    private BusinessDay() {}

    public static LocalDate today() {
        return of(LocalDateTime.now());
    }

    public static LocalDate of(LocalDateTime moment) {
        return moment.toLocalTime().isBefore(START) ? moment.toLocalDate().minusDays(1) : moment.toLocalDate();
    }

    /** Số phút từ {@code from} đến {@code to}; nếu qua nửa đêm (to < from) thì cộng thêm 24 giờ. */
    public static long minutesBetween(LocalTime from, LocalTime to) {
        long minutes = Duration.between(from, to).toMinutes();
        return minutes < 0 ? minutes + 24 * 60 : minutes;
    }

    /** Khoá sắp xếp giờ trong một ngày làm việc: 07:00 là sớm nhất, 06:59 sáng hôm sau là muộn nhất. */
    public static int orderKey(LocalTime time) {
        if (time == null) return Integer.MAX_VALUE;
        int minutes = time.toSecondOfDay() - START.toSecondOfDay();
        return minutes < 0 ? minutes + 24 * 3600 : minutes;
    }
}

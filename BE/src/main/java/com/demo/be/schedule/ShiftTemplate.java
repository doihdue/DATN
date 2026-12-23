package com.demo.be.schedule;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Bốn khung ca trực chuẩn của bác sĩ, nối liền nhau phủ kín 24 giờ:
 * Sáng 07:00–12:00, Chiều 12:00–17:00, Tối 17:00–22:00, Đêm 22:00–07:00 hôm sau.
 * <p>
 * Ca Đêm qua nửa đêm được lưu thành 2 bản ghi: {@code D 22:00–23:59:59} và {@code D+1 00:00–07:00},
 * nhờ vậy các phần kiểm tra trùng lịch / tìm ca đang trực vẫn tính trong từng ngày như cũ.
 */
public enum ShiftTemplate {

    SANG("CA_SÁNG", "Sáng", LocalTime.of(7, 0), LocalTime.of(12, 0), true),
    CHIEU("CA_CHIỀU", "Chiều", LocalTime.of(12, 0), LocalTime.of(17, 0), true),
    TOI("CA_TỐI", "Tối", LocalTime.of(17, 0), LocalTime.of(22, 0), true),
    DEM("CA_ĐÊM", "Đêm", LocalTime.of(22, 0), LocalTime.of(7, 0), false);

    /** Giờ kết thúc lưu trong DB cho đoạn trước nửa đêm (kiểu TIME không có 24:00). */
    public static final LocalTime END_OF_DAY = LocalTime.of(23, 59, 59);
    public static final String NIGHT_CODE = "CA_ĐÊM";

    private final String code;
    private final String label;
    private final LocalTime start;
    private final LocalTime end;
    private final boolean bookable;

    ShiftTemplate(String code, String label, LocalTime start, LocalTime end, boolean bookable) {
        this.code = code;
        this.label = label;
        this.start = start;
        this.end = end;
        this.bookable = bookable;
    }

    public String code() { return code; }
    public String label() { return label; }
    public LocalTime start() { return start; }
    public LocalTime end() { return end; }
    /** Ca có mở đặt lịch online không (ca Đêm chỉ trực, lấy số tại quầy và cấp cứu). */
    public boolean bookable() { return bookable; }
    public boolean overnight() { return !end.isAfter(start); }

    /** Thời điểm bắt đầu / kết thúc thật của ca bắt đầu vào ngày {@code date}. */
    public LocalDateTime startAt(LocalDate date) { return date.atTime(start); }
    public LocalDateTime endAt(LocalDate date) { return overnight() ? date.plusDays(1).atTime(end) : date.atTime(end); }

    /** Các bản ghi cần lưu cho ca bắt đầu vào ngày {@code date}. */
    public List<Segment> segments(LocalDate date) {
        if (!overnight()) {
            return List.of(new Segment(date, start, end));
        }
        return List.of(new Segment(date, start, END_OF_DAY), new Segment(date.plusDays(1), LocalTime.MIDNIGHT, end));
    }

    public static Optional<ShiftTemplate> fromCode(String code) {
        if (code == null) return Optional.empty();
        return Arrays.stream(values()).filter(t -> t.code.equals(code.trim())).findFirst();
    }

    /** Khung ca khớp đúng giờ bắt đầu và kết thúc (ca Đêm: 22:00 → 07:00). */
    public static Optional<ShiftTemplate> fromTimes(LocalTime start, LocalTime end) {
        if (start == null || end == null) return Optional.empty();
        return Arrays.stream(values()).filter(t -> t.start.equals(start) && t.end.equals(end)).findFirst();
    }

    /** Bản ghi có phải là một nửa của ca Đêm không (đoạn 22:00–24:00 hoặc 00:00–07:00). */
    public static boolean isNightSegment(String shiftType, LocalTime start, LocalTime end) {
        if (NIGHT_CODE.equals(shiftType)) return true;
        return (DEM.start.equals(start) && end != null && !end.isBefore(LocalTime.of(23, 59)))
                || (LocalTime.MIDNIGHT.equals(start) && DEM.end.equals(end));
    }

    /** Giờ kết thúc thật của một bản ghi (đoạn kết thúc 23:59:59 được tính là 00:00 hôm sau). */
    public static LocalDateTime realEnd(LocalDate date, LocalTime end) {
        if (!end.isBefore(LocalTime.of(23, 59))) {
            return date.plusDays(1).atStartOfDay();
        }
        return date.atTime(end);
    }

    public record Segment(LocalDate date, LocalTime start, LocalTime end) {}
}

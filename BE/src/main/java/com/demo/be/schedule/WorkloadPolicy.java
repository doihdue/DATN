package com.demo.be.schedule;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Giới hạn giờ làm của bác sĩ khi xếp ca (cấu hình trong application.properties):
 * <ul>
 *   <li>L1: tổng giờ trong một tuần (Thứ 2 – Chủ nhật) không quá {@code schedule.max-hours-per-week} (mặc định 48)</li>
 *   <li>L2: một lần làm liên tục không quá {@code schedule.max-continuous-hours} (mặc định 12)</li>
 *   <li>L3: giữa hai lần làm phải nghỉ ít nhất {@code schedule.min-rest-hours} (mặc định 12)</li>
 * </ul>
 * Hai ca cách nhau dưới {@code schedule.continuous-gap-minutes} phút được coi là làm liên tục.
 */
@Component
public class WorkloadPolicy {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM");
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("HH:mm dd/MM");

    private final int maxHoursPerWeek;
    private final int maxContinuousHours;
    private final int minRestHours;
    private final int continuousGapMinutes;

    public WorkloadPolicy(
            @Value("${schedule.max-hours-per-week:48}") int maxHoursPerWeek,
            @Value("${schedule.max-continuous-hours:12}") int maxContinuousHours,
            @Value("${schedule.min-rest-hours:12}") int minRestHours,
            @Value("${schedule.continuous-gap-minutes:60}") int continuousGapMinutes) {
        this.maxHoursPerWeek = maxHoursPerWeek;
        this.maxContinuousHours = maxContinuousHours;
        this.minRestHours = minRestHours;
        this.continuousGapMinutes = continuousGapMinutes;
    }

    public int maxHoursPerWeek() { return maxHoursPerWeek; }

    /** Thứ 2 của tuần chứa ngày {@code date}. */
    public static LocalDate weekStart(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** Khoảng ngày cần nạp lịch cũ để kiểm tra các ca mới trong [from, to]: trọn các tuần liên quan, dư 1 ngày hai đầu. */
    public static LocalDate loadFrom(LocalDate from) { return weekStart(from).minusDays(1); }
    public static LocalDate loadTo(LocalDate to) { return weekStart(to).plusDays(7); }

    /** Tổng số giờ (lẻ đến phút) của các ca bắt đầu trong tuần chứa {@code day}. */
    public static double weekHours(List<TimeSlot> slots, LocalDate day) {
        LocalDateTime from = weekStart(day).atStartOfDay();
        LocalDateTime to = from.plusDays(7);
        long minutes = slots.stream()
                .filter(s -> !s.start().isBefore(from) && s.start().isBefore(to))
                .mapToLong(TimeSlot::minutes).sum();
        return minutes / 60.0;
    }

    /**
     * Kiểm tra thêm các ca {@code added} vào lịch đang có {@code existing} của một bác sĩ.
     * Chỉ xét các lần làm / tuần có dính tới ca mới, để dữ liệu cũ (xếp trước khi có luật) không chặn thao tác khác.
     *
     * @return thông báo vi phạm đầu tiên, rỗng nếu hợp lệ
     */
    public Optional<String> findViolation(String doctorName, List<TimeSlot> existing, List<TimeSlot> added) {
        if (added.isEmpty()) return Optional.empty();

        // L1: giờ trong tuần
        Set<LocalDate> weeks = new LinkedHashSet<>();
        added.forEach(s -> weeks.add(weekStart(s.start().toLocalDate())));
        for (LocalDate monday : weeks) {
            double before = weekHours(existing, monday);
            double after = before + weekHours(added, monday);
            if (after > maxHoursPerWeek + 1e-9) {
                return Optional.of(String.format("Bác sĩ %s đã có %s giờ trong tuần %s–%s, thêm ca này thành %s giờ (tối đa %d giờ/tuần)",
                        doctorName, fmt(before), monday.format(DAY), monday.plusDays(6).format(DAY), fmt(after), maxHoursPerWeek));
            }
        }

        // Gộp các ca thành từng "lần làm" liên tục
        List<Item> items = new ArrayList<>();
        existing.forEach(s -> items.add(new Item(s, false)));
        added.forEach(s -> items.add(new Item(s, true)));
        items.sort(Comparator.comparing((Item i) -> i.slot.start()));

        List<Block> blocks = new ArrayList<>();
        for (Item item : items) {
            Block last = blocks.isEmpty() ? null : blocks.get(blocks.size() - 1);
            if (last != null && Duration.between(last.end, item.slot.start()).toMinutes() < continuousGapMinutes) {
                if (item.slot.end().isAfter(last.end)) last.end = item.slot.end();
                last.hasNew |= item.isNew;
            } else {
                blocks.add(new Block(item.slot.start(), item.slot.end(), item.isNew));
            }
        }

        // L2: một lần làm liên tục
        for (Block b : blocks) {
            if (!b.hasNew) continue;
            double hours = Duration.between(b.start, b.end).toMinutes() / 60.0;
            if (hours > maxContinuousHours + 1e-9) {
                return Optional.of(String.format("Bác sĩ %s sẽ làm liên tục %s giờ (%s → %s), vượt quá %d giờ cho phép",
                        doctorName, fmt(hours), b.start.format(DAY_TIME), b.end.format(DAY_TIME), maxContinuousHours));
            }
        }

        // L3: nghỉ giữa hai lần làm
        for (int i = 0; i + 1 < blocks.size(); i++) {
            Block prev = blocks.get(i);
            Block next = blocks.get(i + 1);
            if (!prev.hasNew && !next.hasNew) continue;
            double rest = Duration.between(prev.end, next.start).toMinutes() / 60.0;
            if (rest < minRestHours - 1e-9) {
                return Optional.of(String.format("Bác sĩ %s chỉ được nghỉ %s giờ giữa hai lần làm (%s → %s), cần nghỉ ít nhất %d giờ",
                        doctorName, fmt(rest), prev.end.format(DAY_TIME), next.start.format(DAY_TIME), minRestHours));
            }
        }
        return Optional.empty();
    }

    static String fmt(double hours) {
        double rounded = Math.round(hours * 10) / 10.0;
        return rounded == Math.floor(rounded) ? String.valueOf((long) rounded) : String.valueOf(rounded).replace('.', ',');
    }

    private record Item(TimeSlot slot, boolean isNew) {}

    private static final class Block {
        final LocalDateTime start;
        LocalDateTime end;
        boolean hasNew;

        Block(LocalDateTime start, LocalDateTime end, boolean hasNew) {
            this.start = start;
            this.end = end;
            this.hasNew = hasNew;
        }
    }
}

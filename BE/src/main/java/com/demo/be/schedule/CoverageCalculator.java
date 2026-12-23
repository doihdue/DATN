package com.demo.be.schedule;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Tính độ phủ ca trực: trong một khoảng thời gian, lúc nào cũng có ít nhất 1 bác sĩ hay không. */
public final class CoverageCalculator {

    private CoverageCalculator() {}

    /** Các khoảng trong [from, to) không có bác sĩ nào trực. Rỗng nghĩa là phủ kín. */
    public static List<TimeSlot> gaps(List<TimeSlot> slots, LocalDateTime from, LocalDateTime to) {
        List<TimeSlot> relevant = slots.stream()
                .filter(s -> s.overlaps(from, to))
                .sorted(Comparator.comparing(TimeSlot::start))
                .toList();
        List<TimeSlot> gaps = new ArrayList<>();
        LocalDateTime cursor = from;
        for (TimeSlot s : relevant) {
            if (s.start().isAfter(cursor)) {
                gaps.add(new TimeSlot(cursor, s.start().isBefore(to) ? s.start() : to));
            }
            if (s.end().isAfter(cursor)) cursor = s.end();
            if (!cursor.isBefore(to)) break;
        }
        if (cursor.isBefore(to)) gaps.add(new TimeSlot(cursor, to));
        return gaps;
    }

    public static boolean isCovered(List<TimeSlot> slots, LocalDateTime from, LocalDateTime to) {
        return gaps(slots, from, to).isEmpty();
    }
}

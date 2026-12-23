package com.demo.be.schedule;

import com.demo.be.model.WorkSchedule;

import java.time.Duration;
import java.time.LocalDateTime;

/** Một khoảng thời gian làm việc thật (có ngày), dùng để tính giờ làm và độ phủ ca trực. */
public record TimeSlot(LocalDateTime start, LocalDateTime end) {

    public static TimeSlot of(WorkSchedule ws) {
        return new TimeSlot(ws.getWorkDate().atTime(ws.getStartTime()),
                ShiftTemplate.realEnd(ws.getWorkDate(), ws.getEndTime()));
    }

    public static TimeSlot of(ShiftTemplate.Segment s) {
        return new TimeSlot(s.date().atTime(s.start()), ShiftTemplate.realEnd(s.date(), s.end()));
    }

    public long minutes() {
        return Duration.between(start, end).toMinutes();
    }

    public boolean overlaps(LocalDateTime from, LocalDateTime to) {
        return start.isBefore(to) && end.isAfter(from);
    }
}

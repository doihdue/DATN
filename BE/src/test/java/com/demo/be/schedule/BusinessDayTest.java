package com.demo.be.schedule;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Ngày làm việc của hàng đợi bắt đầu 07:00 để ca Đêm qua nửa đêm không bị tách đôi. */
class BusinessDayTest {

    private final LocalDate d = LocalDate.of(2026, 12, 22);

    @Test
    void beforeSevenBelongsToPreviousDay() {
        assertThat(BusinessDay.of(d.atTime(23, 50))).isEqualTo(d);
        assertThat(BusinessDay.of(d.plusDays(1).atTime(0, 10))).isEqualTo(d);
        assertThat(BusinessDay.of(d.plusDays(1).atTime(6, 59))).isEqualTo(d);
        assertThat(BusinessDay.of(d.plusDays(1).atTime(7, 0))).isEqualTo(d.plusDays(1));
    }

    @Test
    void minutesBetweenAcrossMidnight() {
        assertThat(BusinessDay.minutesBetween(LocalTime.of(23, 50), LocalTime.of(0, 10))).isEqualTo(20);
        assertThat(BusinessDay.minutesBetween(LocalTime.of(8, 0), LocalTime.of(8, 25))).isEqualTo(25);
    }

    @Test
    void orderKeyPutsAfterMidnightTicketsLast() {
        List<LocalTime> checkIns = new ArrayList<>(List.of(LocalTime.of(0, 10), LocalTime.of(23, 50), LocalTime.of(7, 5)));
        checkIns.sort(Comparator.comparingInt(BusinessDay::orderKey));
        assertThat(checkIns).containsExactly(LocalTime.of(7, 5), LocalTime.of(23, 50), LocalTime.of(0, 10));
    }

    @Test
    void nightShiftTemplateSplitsAtMidnight() {
        List<ShiftTemplate.Segment> segments = ShiftTemplate.DEM.segments(d);
        assertThat(segments).hasSize(2);
        assertThat(TimeSlot.of(segments.get(0)).end()).isEqualTo(d.plusDays(1).atStartOfDay());
        assertThat(TimeSlot.of(segments.get(1)).start()).isEqualTo(LocalDateTime.of(d.plusDays(1), LocalTime.MIDNIGHT));
        assertThat(ShiftTemplate.DEM.endAt(d)).isEqualTo(d.plusDays(1).atTime(7, 0));
    }
}

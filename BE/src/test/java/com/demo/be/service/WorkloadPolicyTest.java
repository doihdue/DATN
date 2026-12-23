package com.demo.be.service;

import com.demo.be.schedule.TimeSlot;
import com.demo.be.schedule.WorkloadPolicy;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Ba luật giới hạn giờ làm: 48 giờ/tuần, liên tục ≤ 12 giờ, nghỉ ≥ 12 giờ. */
class WorkloadPolicyTest {

    private final WorkloadPolicy policy = new WorkloadPolicy(48, 12, 12, 60);
    private final LocalDate monday = LocalDate.of(2026, 12, 21);

    private TimeSlot slot(LocalDate day, int fromHour, int toHour) {
        LocalDateTime from = day.atTime(fromHour, 0);
        LocalDateTime to = toHour == 24 ? day.plusDays(1).atStartOfDay() : day.atTime(toHour, 0);
        return new TimeSlot(from, to);
    }

    @Test
    void morningPlusAfternoon_tenHours_isAllowed() {
        assertThat(policy.findViolation("A", List.of(slot(monday, 7, 12)), List.of(slot(monday, 12, 17)))).isEmpty();
    }

    @Test
    void morningAfternoonEvening_fifteenHours_isBlocked() {
        assertThat(policy.findViolation("A", List.of(slot(monday, 7, 12), slot(monday, 12, 17)), List.of(slot(monday, 17, 22))))
                .get().asString().contains("liên tục 15 giờ");
    }

    @Test
    void eveningThenNextMorning_nineHoursRest_isBlocked() {
        assertThat(policy.findViolation("A", List.of(slot(monday, 17, 22)), List.of(slot(monday.plusDays(1), 7, 12))))
                .get().asString().contains("nghỉ 9 giờ");
    }

    @Test
    void nightThenNextNight_isAllowed() {
        List<TimeSlot> night1 = List.of(slot(monday, 22, 24), slot(monday.plusDays(1), 0, 7));
        List<TimeSlot> night2 = List.of(slot(monday.plusDays(1), 22, 24), slot(monday.plusDays(2), 0, 7));
        assertThat(policy.findViolation("A", night1, night2)).isEmpty();
    }

    @Test
    void exactlyFortyEightHours_isAllowed_fiftyIsBlocked() {
        List<TimeSlot> existing = new ArrayList<>();
        for (int i = 0; i < 4; i++) existing.add(slot(monday.plusDays(i), 7, 17)); // 40 giờ
        assertThat(policy.findViolation("A", existing, List.of(slot(monday.plusDays(4), 7, 12), slot(monday.plusDays(5), 7, 10))))
                .isEmpty(); // 48 giờ
        assertThat(policy.findViolation("A", existing, List.of(slot(monday.plusDays(4), 7, 17))))
                .get().asString().contains("thành 50 giờ");
    }

    @Test
    void continuousAcrossSundayToMonday_isDetected() {
        LocalDate sunday = monday.minusDays(1);
        List<TimeSlot> existing = List.of(slot(sunday, 17, 22), slot(sunday, 22, 24));
        assertThat(policy.findViolation("A", existing, List.of(slot(monday, 0, 7))))
                .get().asString().contains("liên tục 14 giờ");
    }

    @Test
    void oldViolationsNotTouchingNewShift_doNotBlock() {
        // Dữ liệu cũ đã liên tục 15 giờ vào thứ 2, thêm 1 ca vào thứ 5 vẫn được
        List<TimeSlot> existing = List.of(slot(monday, 7, 22));
        assertThat(policy.findViolation("A", existing, List.of(slot(monday.plusDays(3), 7, 12)))).isEmpty();
    }
}

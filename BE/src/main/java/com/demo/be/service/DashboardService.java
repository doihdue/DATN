package com.demo.be.service;

import com.demo.be.dto.dashboard.DailyStatDto;
import com.demo.be.dto.dashboard.DashboardOverviewResponse;
import com.demo.be.dto.dashboard.RoomStatDto;
import com.demo.be.dto.dashboard.WaitPredictionAccuracyDto;
import com.demo.be.model.Appointment;
import com.demo.be.model.ExaminationRoom;
import com.demo.be.model.QueueTicket;
import com.demo.be.model.WorkSchedule;
import com.demo.be.repository.AppointmentRepository;
import com.demo.be.repository.ExaminationRoomRepository;
import com.demo.be.repository.QueueTicketRepository;
import com.demo.be.repository.WorkScheduleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class DashboardService {

    private final QueueTicketRepository queueTicketRepository;
    private final AppointmentRepository appointmentRepository;
    private final ExaminationRoomRepository examinationRoomRepository;
    private final WorkScheduleRepository workScheduleRepository;

    /** @param date nếu có thì chỉ thống kê riêng ngày này và bỏ qua {@code period} */
    @Transactional(readOnly = true)
    public DashboardOverviewResponse getOverview(String period, Long roomId, LocalDate date) {
        LocalDate today = LocalDate.now();
        LocalDate fromDate;
        LocalDate toDate = today;

        String safePeriod = (period != null) ? period.trim().toUpperCase() : "WEEK";
        if (date != null) {
            safePeriod = date.equals(today) ? "TODAY" : "DAY";
        }
        switch (safePeriod) {
            case "DAY":
                // DAY chỉ hợp lệ khi có ngày cụ thể
                fromDate = (date != null) ? date : today;
                toDate = fromDate;
                break;
            case "TODAY":
                fromDate = today;
                break;
            case "MONTH":
                fromDate = today.minusDays(29);
                break;
            case "WEEK":
            default:
                safePeriod = "WEEK";
                fromDate = today.minusDays(6);
                break;
        }

        // Ngày dùng cho số ca đang chờ và lịch trực theo phòng
        boolean specificDay = !toDate.equals(today);
        LocalDate referenceDate = toDate;

        // 1. Lấy toàn bộ phiếu tiếp đón / vé khám trong khoảng thời gian
        List<QueueTicket> allTickets = queueTicketRepository.findByTicketDateBetween(fromDate, toDate);
        if (roomId != null) {
            allTickets = allTickets.stream()
                    .filter(t -> t.getExaminationRoom() != null && roomId.equals(t.getExaminationRoom().getId()))
                    .collect(Collectors.toList());
        }

        long totalTickets = allTickets.size();
        long totalCompleted = allTickets.stream()
                .filter(t -> "COMPLETED".equalsIgnoreCase(t.getStatus()))
                .count();

        long todayTickets = allTickets.stream()
                .filter(t -> today.equals(t.getTicketDate()))
                .count();
        long todayCompleted = allTickets.stream()
                .filter(t -> today.equals(t.getTicketDate()) && "COMPLETED".equalsIgnoreCase(t.getStatus()))
                .count();

        // 2. Phân bổ trạng thái
        Map<String, Long> statusDistribution = new HashMap<>();
        statusDistribution.put("WAITING", 0L);
        statusDistribution.put("CALLED", 0L);
        statusDistribution.put("IN_PROGRESS", 0L);
        statusDistribution.put("COMPLETED", 0L);
        statusDistribution.put("SKIPPED", 0L);
        statusDistribution.put("CANCELLED", 0L);

        for (QueueTicket t : allTickets) {
            String status = (t.getStatus() != null) ? t.getStatus().toUpperCase() : "WAITING";
            statusDistribution.put(status, statusDistribution.getOrDefault(status, 0L) + 1L);
        }

        // 3. Tính toán thời gian chờ trung bình (phút)
        // null = chưa có dữ liệu thời gian chờ trong khoảng thời gian này
        Double avgWaitingMinutes = calculateAverageWaitMinutes(allTickets);
        String waitTimeAssessment;
        if (avgWaitingMinutes == null) {
            waitTimeAssessment = null;
        } else if (avgWaitingMinutes <= 15.0) {
            waitTimeAssessment = "EXCELLENT";
        } else if (avgWaitingMinutes <= 30.0) {
            waitTimeAssessment = "NORMAL";
        } else {
            waitTimeAssessment = "HIGH";
        }

        // 4. Lịch hẹn và tỷ lệ huỷ lịch hẹn
        List<Appointment> appointments = appointmentRepository.findByAppointmentDateBetween(fromDate, toDate);
        long totalAppointments = appointments.size();
        long cancelledAppointments = appointments.stream()
                .filter(a -> "CANCELLED".equalsIgnoreCase(a.getStatus()))
                .count();
        long confirmedAppointments = appointments.stream()
                .filter(a -> "CONFIRMED".equalsIgnoreCase(a.getStatus()))
                .count();
        long completedAppointments = appointments.stream()
                .filter(a -> "COMPLETED".equalsIgnoreCase(a.getStatus()))
                .count();

        long noShowAppointments = appointments.stream()
                .filter(a -> "NO_SHOW".equalsIgnoreCase(a.getStatus()))
                .count();
        // Mẫu số tỷ lệ quá hẹn: chỉ các lịch đã "đến hạn" và chưa bị huỷ, tức đã biết bệnh nhân
        // có đến hay không (CHECKED_IN, COMPLETED, NO_SHOW). Lịch huỷ và lịch chưa tới giờ
        // (PENDING/CONFIRMED) không tính, nếu không tỷ lệ sẽ bị kéo thấp hơn thực tế.
        long dueAppointments = appointments.stream()
                .filter(a -> NO_SHOW_DENOMINATOR_STATUSES.contains(
                        a.getStatus() == null ? "" : a.getStatus().toUpperCase()))
                .count();

        double cancellationRate = 0.0;
        if (totalAppointments > 0) {
            cancellationRate = Math.round(((cancelledAppointments * 100.0) / totalAppointments) * 10.0) / 10.0;
        }
        double noShowRate = calculateNoShowRate(noShowAppointments, dueAppointments);

        // 5. Thống kê từng ngày (Daily Stats) cho Line Chart
        List<DailyStatDto> dailyStats = new ArrayList<>();
        LocalDate cur = fromDate;
        while (!cur.isAfter(toDate)) {
            final LocalDate dateCursor = cur;
            List<QueueTicket> dayTickets = allTickets.stream()
                    .filter(t -> dateCursor.equals(t.getTicketDate()))
                    .collect(Collectors.toList());

            long dayTotal = dayTickets.size();
            long dayComp = dayTickets.stream()
                    .filter(t -> "COMPLETED".equalsIgnoreCase(t.getStatus()))
                    .count();
            long dayMissed = dayTickets.stream()
                    .filter(t -> "SKIPPED".equalsIgnoreCase(t.getStatus()) || "CANCELLED".equalsIgnoreCase(t.getStatus()))
                    .count();
            Double dayWait = calculateAverageWaitMinutes(dayTickets);
            List<Appointment> dayAppointments = appointments.stream()
                    .filter(a -> dateCursor.equals(a.getAppointmentDate()))
                    .collect(Collectors.toList());

            dailyStats.add(DailyStatDto.builder()
                    .date(dateCursor)
                    .dayOfWeek(getDayOfWeekVietnamese(dateCursor.getDayOfWeek()))
                    .totalTickets(dayTotal)
                    .completedExaminations(dayComp)
                    .missedTickets(dayMissed)
                    .avgWaitingMinutes(dayWait)
                    .totalAppointments(dayAppointments.size())
                    .cancelledAppointments(dayAppointments.stream()
                            .filter(a -> "CANCELLED".equalsIgnoreCase(a.getStatus())).count())
                    .noShowAppointments(dayAppointments.stream()
                            .filter(a -> "NO_SHOW".equalsIgnoreCase(a.getStatus())).count())
                    .build());

            cur = cur.plusDays(1);
        }

        // 6. Hiệu suất theo từng phòng khám (Room Stats)
        List<ExaminationRoom> rooms = examinationRoomRepository.findExamRooms();
        // Gom các ca trực trong ngày (bỏ ca đã huỷ) theo phòng để xác định bác sĩ đang trực
        LocalTime nowTime = LocalTime.now();
        Map<Long, List<WorkSchedule>> roomSchedulesOfDay = workScheduleRepository.findByWorkDate(referenceDate).stream()
                .filter(ws -> ws.getExaminationRoom() != null && ws.getDoctor() != null)
                .filter(ws -> !"CANCELLED".equalsIgnoreCase(ws.getStatus()))
                .collect(Collectors.groupingBy(ws -> ws.getExaminationRoom().getId()));

        List<RoomStatDto> roomStats = new ArrayList<>();
        for (ExaminationRoom room : rooms) {
            List<QueueTicket> roomTickets = allTickets.stream()
                    .filter(t -> t.getExaminationRoom() != null && room.getId().equals(t.getExaminationRoom().getId()))
                    .collect(Collectors.toList());

            long rTotal = roomTickets.size();
            long rComp = roomTickets.stream()
                    .filter(t -> "COMPLETED".equalsIgnoreCase(t.getStatus()))
                    .count();
            long rWaiting = roomTickets.stream()
                    .filter(t -> referenceDate.equals(t.getTicketDate()) && "WAITING".equalsIgnoreCase(t.getStatus()))
                    .count();

            Double rAvgWait = calculateAverageWaitMinutes(roomTickets);
            double utilizationRate = (rTotal > 0) ? Math.round(((rComp * 100.0) / rTotal) * 10.0) / 10.0 : 0.0;

            List<WorkSchedule> schedulesOfRoom = roomSchedulesOfDay.getOrDefault(room.getId(), List.of());
            // Xem ngày khác hôm nay thì không có khái niệm "đang trực": liệt kê mọi bác sĩ có ca trong ngày
            WorkSchedule onDuty = specificDay ? null : findOnDutySchedule(schedulesOfRoom, nowTime);
            String activeDoctor;
            String specialtyName = null;
            if (onDuty != null) {
                activeDoctor = onDuty.getDoctor().getFullName();
                if (onDuty.getDoctor().getSpecialty() != null) {
                    specialtyName = onDuty.getDoctor().getSpecialty().getName();
                }
            } else if (specificDay && !schedulesOfRoom.isEmpty()) {
                activeDoctor = schedulesOfRoom.stream()
                        .sorted(Comparator.comparing(WorkSchedule::getStartTime,
                                Comparator.nullsLast(Comparator.naturalOrder())))
                        .map(ws -> ws.getDoctor().getFullName())
                        .distinct()
                        .collect(Collectors.joining(", "));
            } else {
                activeDoctor = schedulesOfRoom.isEmpty() ? "Chưa phân công" : "Ngoài giờ trực";
            }

            roomStats.add(RoomStatDto.builder()
                    .roomId(room.getId())
                    .roomNumber(room.getRoomNumber())
                    .roomName(room.getRoomName())
                    .floor(room.getFloor())
                    .activeDoctorName(activeDoctor)
                    .specialtyName(specialtyName)
                    .totalTickets(rTotal)
                    .completedCount(rComp)
                    .waitingCount(rWaiting)
                    .avgWaitingMinutes(rAvgWait)
                    .utilizationRate(utilizationRate)
                    .build());
        }

        return DashboardOverviewResponse.builder()
                .period(safePeriod)
                .fromDate(fromDate)
                .toDate(toDate)
                .totalTickets(totalTickets)
                .totalExaminationsCompleted(totalCompleted)
                .todayTickets(todayTickets)
                .todayCompleted(todayCompleted)
                .avgWaitingMinutes(avgWaitingMinutes)
                .waitTimeAssessment(waitTimeAssessment)
                .waitPredictionAccuracy(calculatePredictionAccuracy(allTickets))
                .totalAppointments(totalAppointments)
                .confirmedAppointments(confirmedAppointments)
                .completedAppointments(completedAppointments)
                .cancelledAppointments(cancelledAppointments)
                .cancellationRate(cancellationRate)
                .noShowAppointments(noShowAppointments)
                .noShowRate(noShowRate)
                .dueAppointments(dueAppointments)
                .statusDistribution(statusDistribution)
                .dailyStats(dailyStats)
                .roomStats(roomStats)
                .build();
    }

    static final Set<String> NO_SHOW_DENOMINATOR_STATUSES = Set.of("CHECKED_IN", "COMPLETED", "NO_SHOW");

    /** % lịch quá hẹn trên số lịch đã đến hạn; 0 khi chưa có lịch nào đến hạn. */
    static double calculateNoShowRate(long noShow, long due) {
        return due > 0 ? round1(noShow * 100.0 / due) : 0.0;
    }

    static final int PREDICTION_TOLERANCE_MINUTES = 5;

    // So dự đoán lưu lúc lấy số với thời gian chờ thực tế (chỉ các vé đã được gọi)
    static WaitPredictionAccuracyDto calculatePredictionAccuracy(List<QueueTicket> tickets) {
        long n = 0, within = 0, baselineN = 0;
        double absSum = 0, signedSum = 0, baselineAbsSum = 0;
        for (QueueTicket t : tickets) {
            Integer predicted = t.getEstimatedWaitingMinutes();
            Integer actual = t.getActualWaitingMinutes();
            if (predicted == null || actual == null) continue;
            int error = predicted - actual;
            n++;
            absSum += Math.abs(error);
            signedSum += error;
            if (Math.abs(error) <= PREDICTION_TOLERANCE_MINUTES) within++;
            if (t.getBaselineWaitingMinutes() != null) {
                baselineN++;
                baselineAbsSum += Math.abs(t.getBaselineWaitingMinutes() - actual);
            }
        }
        return WaitPredictionAccuracyDto.builder()
                .sampleCount(n)
                .meanAbsoluteError(n > 0 ? round1(absSum / n) : 0)
                .baselineMeanAbsoluteError(baselineN > 0 ? round1(baselineAbsSum / baselineN) : null)
                .meanError(n > 0 ? round1(signedSum / n) : 0)
                .toleranceMinutes(PREDICTION_TOLERANCE_MINUTES)
                .withinToleranceRate(n > 0 ? round1(within * 100.0 / n) : 0)
                .build();
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    /** Thời gian chờ trung bình (phút); null nếu không có vé nào đo được thời gian chờ. */
    static Double calculateAverageWaitMinutes(List<QueueTicket> tickets) {
        if (tickets == null || tickets.isEmpty()) {
            return null;
        }

        List<Long> waitDurations = new ArrayList<>();
        for (QueueTicket t : tickets) {
            LocalTime checkIn = t.getCheckInTime();
            LocalTime callOrStart = (t.getStartTime() != null) ? t.getStartTime() : t.getCallTime();

            // Chỉ tính vé đã được gọi (có giờ thực tế). Không lấp bằng số ước tính:
            // trộn dự đoán vào số thực đo sẽ làm chỉ số tự xác nhận mô hình dự đoán.
            if (checkIn != null && callOrStart != null) {
                long minutes = Duration.between(checkIn, callOrStart).toMinutes();
                if (minutes >= 0 && minutes <= 360) {
                    waitDurations.add(minutes);
                }
            }
        }

        if (waitDurations.isEmpty()) {
            return null; // Chưa có dữ liệu thời gian chờ
        }

        double sum = 0;
        for (Long m : waitDurations) {
            sum += m;
        }
        double avg = sum / waitDurations.size();
        return Math.round(avg * 10.0) / 10.0;
    }

    /**
     * Ca trực đang diễn ra tại thời điểm {@code now} (startTime <= now < endTime).
     * Nếu nhiều ca chồng nhau thì lấy ca bắt đầu muộn nhất (ca vừa nhận phòng).
     */
    static WorkSchedule findOnDutySchedule(List<WorkSchedule> schedules, LocalTime now) {
        return schedules.stream()
                .filter(ws -> ws.getStartTime() != null && ws.getEndTime() != null)
                .filter(ws -> !now.isBefore(ws.getStartTime()) && now.isBefore(ws.getEndTime()))
                .max(Comparator.comparing(WorkSchedule::getStartTime))
                .orElse(null);
    }

    private String getDayOfWeekVietnamese(DayOfWeek dow) {
        switch (dow) {
            case MONDAY: return "Thứ 2";
            case TUESDAY: return "Thứ 3";
            case WEDNESDAY: return "Thứ 4";
            case THURSDAY: return "Thứ 5";
            case FRIDAY: return "Thứ 6";
            case SATURDAY: return "Thứ 7";
            case SUNDAY: return "Chủ nhật";
            default: return dow.toString();
        }
    }
}

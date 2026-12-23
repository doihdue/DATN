package com.demo.be.service;

import com.demo.be.model.Doctor;
import com.demo.be.model.QueueTicket;
import com.demo.be.model.WorkSchedule;
import com.demo.be.repository.QueueTicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Duration;
import com.demo.be.schedule.BusinessDay;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Dự đoán thời gian chờ cho các vé trong hàng đợi của một phòng khám.
 *
 * <pre>
 * chờ(vé thứ i) = thời gian tới đầu ca trực (nếu bác sĩ chưa vào ca)
 *               + thời gian còn lại của ca đang khám (IN_PROGRESS)
 *               + thời gian khám người đang được gọi (CALLED)
 *               + Σ thời gian đọc kết quả của các vé đã có kết quả CLS (RESULTS_READY, bác sĩ ưu tiên gọi lại)
 *               + i × thời gian khám dự kiến × (1 − tỷ lệ vắng mặt / huỷ)
 * </pre>
 *
 * Thời gian khám dự kiến được học từ dữ liệu thật: trung vị các ca khám gần nhất của bác sĩ,
 * co về giá trị cấu hình {@code averageConsultationTime} khi số mẫu còn ít.
 */
@Service
@RequiredArgsConstructor
public class WaitTimeEstimator {

    static final int DEFAULT_CONSULT_MINUTES = 15;
    // Số ca gần nhất dùng để ước lượng thời gian khám
    static final int CONSULT_SAMPLE_SIZE = 30;
    // Trọng số của giá trị cấu hình: cần khoảng 5 ca thật thì dữ liệu thật và cấu hình nặng ngang nhau
    static final int PRIOR_WEIGHT = 5;
    // Bỏ các ca bất thường (bấm nhầm, quên kết thúc ca) khi ước lượng
    static final int MIN_VALID_CONSULT_MINUTES = 2;
    static final int MAX_VALID_CONSULT_MINUTES = 60;
    // Ca quay lại đọc kết quả cận lâm sàng ngắn hơn ca khám lần đầu
    static final double FOLLOW_UP_FACTOR = 0.4;

    static final int NO_SHOW_LOOKBACK_DAYS = 14;
    static final int MIN_NO_SHOW_SAMPLE = 20;
    static final double MAX_NO_SHOW_RATE = 0.3;
    private static final Set<String> NO_SHOW_STATUSES = Set.of("SKIPPED", "CANCELLED");

    private final QueueTicketRepository queueTicketRepository;
    private final WorkScheduleService workScheduleService;

    /** Dự đoán cho một vé đang chờ. */
    public record TicketForecast(int aheadCount, int waitMinutes, LocalTime expectedCallTime, int baselineMinutes) {
        public int position() {
            return aheadCount + 1;
        }
    }

    /**
     * Dự đoán cho toàn bộ hàng đợi của phòng.
     *
     * @param tickets          dự đoán theo id vé (chỉ các vé WAITING)
     * @param newcomerWaitMinutes số phút một bệnh nhân lấy số ngay bây giờ phải chờ
     */
    public record RoomForecast(Map<Long, TicketForecast> tickets, int newcomerWaitMinutes,
                               double consultMinutes, double noShowRate) {
        public Optional<TicketForecast> forTicket(QueueTicket ticket) {
            return ticket == null || ticket.getId() == null
                    ? Optional.empty()
                    : Optional.ofNullable(tickets.get(ticket.getId()));
        }

        static RoomForecast empty() {
            return new RoomForecast(Map.of(), 0, DEFAULT_CONSULT_MINUTES, 0);
        }
    }

    /** Dự đoán cho hàng đợi hôm nay của phòng, tải dữ liệu từ DB. */
    public RoomForecast forecastRoom(Long roomId) {
        if (roomId == null) return RoomForecast.empty();
        LocalDate today = LocalDate.now();
        LocalTime now = LocalTime.now();

        // Vé theo ngày làm việc của hàng đợi (ca Đêm qua nửa đêm vẫn chung một ngày), ca trực theo ngày lịch
        List<QueueTicket> roomTickets = queueTicketRepository.findRoomQueue(BusinessDay.today(), roomId);
        Optional<WorkSchedule> schedule = workScheduleService.findOnDutySchedule(roomId, today, now);

        Doctor doctor = schedule.map(WorkSchedule::getDoctor)
                .orElseGet(() -> roomTickets.stream()
                        .filter(t -> "WAITING".equals(t.getStatus()) && t.getDoctor() != null)
                        .map(QueueTicket::getDoctor)
                        .findFirst().orElse(null));
        LocalTime shiftStart = schedule.map(WorkSchedule::getStartTime).orElse(null);

        return compute(roomTickets, estimateConsultMinutes(doctor), estimateNoShowRate(roomId, today),
                configuredConsultMinutes(doctor), now, shiftStart);
    }

    /** Thời gian khám dự kiến (phút) của bác sĩ, học từ các ca gần nhất. */
    public double estimateConsultMinutes(Doctor doctor) {
        int prior = configuredConsultMinutes(doctor);
        if (doctor == null || doctor.getId() == null) return prior;

        List<Double> samples = new ArrayList<>();
        for (QueueTicket t : queueTicketRepository.findRecentDirectConsultations(
                doctor.getId(), PageRequest.of(0, CONSULT_SAMPLE_SIZE))) {
            long minutes = BusinessDay.minutesBetween(t.getStartTime(), t.getEndTime());
            if (minutes >= MIN_VALID_CONSULT_MINUTES && minutes <= MAX_VALID_CONSULT_MINUTES) {
                samples.add((double) minutes);
            }
        }
        return blendWithPrior(samples, prior);
    }

    /** Tỷ lệ vé bị nhỡ lượt hoặc huỷ của phòng trong các ngày gần đây (không tính hôm nay vì chưa kết thúc). */
    public double estimateNoShowRate(Long roomId, LocalDate today) {
        LocalDate from = today.minusDays(NO_SHOW_LOOKBACK_DAYS);
        LocalDate to = today.minusDays(1);
        long total = queueTicketRepository.countByExaminationRoomIdAndTicketDateBetween(roomId, from, to);
        if (total < MIN_NO_SHOW_SAMPLE) return 0;
        long noShow = queueTicketRepository.countByExaminationRoomIdAndTicketDateBetweenAndStatusIn(
                roomId, from, to, NO_SHOW_STATUSES);
        return Math.min((double) noShow / total, MAX_NO_SHOW_RATE);
    }

    static int configuredConsultMinutes(Doctor doctor) {
        return doctor != null && doctor.getAverageConsultationTime() != null && doctor.getAverageConsultationTime() > 0
                ? doctor.getAverageConsultationTime()
                : DEFAULT_CONSULT_MINUTES;
    }

    /** Trung vị mẫu co về giá trị cấu hình: (n × trung vị + k × cấu hình) / (n + k). */
    static double blendWithPrior(List<Double> samples, double prior) {
        if (samples == null || samples.isEmpty()) return prior;
        List<Double> sorted = samples.stream().sorted().toList();
        int n = sorted.size();
        double median = n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
        return (n * median + PRIOR_WEIGHT * prior) / (n + PRIOR_WEIGHT);
    }

    /**
     * Phần tính toán thuần (không truy cập DB).
     *
     * @param roomTickets     vé hôm nay của phòng (mọi trạng thái)
     * @param consultMinutes  thời gian khám dự kiến một bệnh nhân
     * @param noShowRate      tỷ lệ người chờ phía trước sẽ vắng mặt / huỷ
     * @param baselineConsult thời gian khám cấu hình, dùng cho dự đoán mốc (công thức cũ)
     * @param shiftStart      giờ bắt đầu ca trực của phòng (null nếu không rõ)
     */
    static RoomForecast compute(List<QueueTicket> roomTickets, double consultMinutes, double noShowRate,
                                int baselineConsult, LocalTime now, LocalTime shiftStart) {
        double busyMinutes = 0;

        // Bác sĩ chưa vào ca: phải đợi tới đầu ca
        if (shiftStart != null && shiftStart.isAfter(now)) {
            busyMinutes += Duration.between(now, shiftStart).toMinutes();
        }

        List<QueueTicket> waiting = new ArrayList<>();
        for (QueueTicket t : roomTickets) {
            String status = t.getStatus();
            if (status == null) continue;
            switch (status) {
                case "IN_PROGRESS" -> {
                    long elapsed = t.getStartTime() != null ? BusinessDay.minutesBetween(t.getStartTime(), now) : 0;
                    busyMinutes += Math.max(consultMinutes - elapsed, 1);
                }
                case "CALLED" -> busyMinutes += consultMinutes;
                case "RESULTS_READY" -> busyMinutes += consultMinutes * FOLLOW_UP_FACTOR;
                case "WAITING" -> waiting.add(t);
                default -> { }
            }
        }

        // Cùng thứ tự với callNext: điểm ưu tiên giảm dần, giờ check-in tăng dần
        waiting.sort(Comparator
                .comparing((QueueTicket t) -> t.getPriorityScore() != null ? t.getPriorityScore() : 0, Comparator.reverseOrder())
                .thenComparing(t -> BusinessDay.orderKey(t.getCheckInTime())));

        double perPatientAhead = consultMinutes * (1 - noShowRate);
        Map<Long, TicketForecast> forecasts = new HashMap<>();
        for (int i = 0; i < waiting.size(); i++) {
            QueueTicket t = waiting.get(i);
            int minutes = (int) Math.round(busyMinutes + i * perPatientAhead);
            if (t.getId() != null) {
                forecasts.put(t.getId(), new TicketForecast(i, minutes, now.plusMinutes(minutes), i * baselineConsult));
            }
        }

        int newcomer = (int) Math.round(busyMinutes + waiting.size() * perPatientAhead);
        return new RoomForecast(forecasts, newcomer, consultMinutes, noShowRate);
    }
}

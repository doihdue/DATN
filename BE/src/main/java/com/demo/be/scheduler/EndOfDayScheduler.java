package com.demo.be.scheduler;

import com.demo.be.repository.LabOrderRepository;
import com.demo.be.repository.QueueTicketRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.demo.be.schedule.BusinessDay;
import java.time.LocalDate;
import java.util.List;

/**
 * Chốt cuối ngày: vé khám và chỉ định xét nghiệm của những ngày trước còn dang dở thì đóng lại,
 * để hàng đợi, danh sách chỉ định của KTV và thống kê chỉ phản ánh ngày đang làm việc.
 * Chạy lúc 00:05 hằng ngày và mỗi lần backend khởi động.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class EndOfDayScheduler {

    // Vé SKIPPED giữ nguyên: đó đã là kết quả cuối (bệnh nhân nhỡ lượt)
    static final List<String> UNFINISHED_TICKET_STATUSES =
            List.of("WAITING", "CALLED", "IN_PROGRESS", "WAITING_FOR_RESULTS", "RESULTS_READY");

    private final QueueTicketRepository queueTicketRepository;
    private final LabOrderRepository labOrderRepository;

    // Chạy lúc 07:05, ngay sau giờ giao ca Đêm sang ca Sáng (ngày làm việc của hàng đợi bắt đầu 07:00)
    @Scheduled(cron = "${queue.end-of-day-cron:0 5 7 * * ?}")
    public void runDaily() {
        try {
            closeBefore(BusinessDay.today());
        } catch (Exception e) {
            log.warn("-> [SCHEDULER] Lỗi khi chốt cuối ngày: {}", e.getMessage());
        }
    }

    @Transactional
    public void closeBefore(LocalDate day) {
        int orders = labOrderRepository.cancelUnfinishedBefore(day.atTime(BusinessDay.START));
        int tickets = queueTicketRepository.cancelUnfinishedBefore(day, UNFINISHED_TICKET_STATUSES);
        if (orders > 0 || tickets > 0) {
            log.info("-> Chốt cuối ngày: huỷ {} chỉ định xét nghiệm và đóng {} vé khám còn dang dở trước {}",
                    orders, tickets, day);
        }
    }
}

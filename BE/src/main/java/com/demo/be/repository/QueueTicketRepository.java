package com.demo.be.repository;

import com.demo.be.model.QueueTicket;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.demo.be.schedule.BusinessDay;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface QueueTicketRepository extends JpaRepository<QueueTicket, Long> {

    Optional<QueueTicket> findByTicketNumberAndTicketDate(String ticketNumber, LocalDate ticketDate);

    // Hàng đợi của phòng trong ngày làm việc, sắp theo điểm ưu tiên rồi giờ check-in.
    // Ngày làm việc bắt đầu 07:00: vé lấy sau nửa đêm (00:00–06:59) xếp sau vé lấy trước nửa đêm của ca Đêm
    default List<QueueTicket> findRoomQueue(LocalDate ticketDate, Long roomId) {
        return findRoomQueueOrdered(ticketDate, roomId, BusinessDay.START);
    }

    default List<QueueTicket> findRoomQueueByStatus(LocalDate ticketDate, Long roomId, String status) {
        return findRoomQueueByStatusOrdered(ticketDate, roomId, status, BusinessDay.START);
    }

    @Query("SELECT q FROM QueueTicket q " +
           "WHERE q.ticketDate = :ticketDate AND q.examinationRoom.id = :roomId " +
           "ORDER BY q.priorityScore DESC, CASE WHEN q.checkInTime < :dayStart THEN 1 ELSE 0 END ASC, q.checkInTime ASC")
    List<QueueTicket> findRoomQueueOrdered(@Param("ticketDate") LocalDate ticketDate,
                                           @Param("roomId") Long roomId,
                                           @Param("dayStart") LocalTime dayStart);

    @Query("SELECT q FROM QueueTicket q " +
           "WHERE q.ticketDate = :ticketDate AND q.examinationRoom.id = :roomId AND q.status = :status " +
           "ORDER BY q.priorityScore DESC, CASE WHEN q.checkInTime < :dayStart THEN 1 ELSE 0 END ASC, q.checkInTime ASC")
    List<QueueTicket> findRoomQueueByStatusOrdered(
            @Param("ticketDate") LocalDate ticketDate,
            @Param("roomId") Long roomId,
            @Param("status") String status,
            @Param("dayStart") LocalTime dayStart
    );

    List<QueueTicket> findByTicketDateAndStatus(LocalDate ticketDate, String status);

    @Query("SELECT COUNT(q) FROM QueueTicket q " +
           "WHERE q.ticketDate = :ticketDate " +
           "AND q.examinationRoom.id = :roomId")
    long countTodayTicketsByRoom(@Param("ticketDate") LocalDate ticketDate, @Param("roomId") Long roomId);

    @Query("SELECT COUNT(q) FROM QueueTicket q " +
           "WHERE q.ticketDate = :ticketDate")
    long countTodayTicketsTotal(@Param("ticketDate") LocalDate ticketDate);

    // Đếm số người đứng trước vé này trong hàng đợi WAITING
    @Query("SELECT COUNT(q) FROM QueueTicket q " +
           "WHERE q.ticketDate = :ticketDate " +
           "AND q.examinationRoom.id = :roomId " +
           "AND q.status = 'WAITING' " +
           "AND (q.priorityScore > :priorityScore " +
           "     OR (q.priorityScore = :priorityScore AND q.checkInTime < :checkInTime))")
    long countWaitingAhead(
            @Param("ticketDate") LocalDate ticketDate,
            @Param("roomId") Long roomId,
            @Param("priorityScore") Integer priorityScore,
            @Param("checkInTime") java.time.LocalTime checkInTime
    );

    List<QueueTicket> findTop20ByTicketDateOrderByIdDesc(LocalDate ticketDate);

    // Vé còn hiệu lực (chưa khám xong / chưa huỷ) của bệnh nhân trong ngày
    @Query("SELECT q FROM QueueTicket q " +
           "WHERE q.ticketDate = :ticketDate AND q.patient.id = :patientId AND q.status IN :statuses")
    List<QueueTicket> findPatientActiveTickets(
            @Param("ticketDate") LocalDate ticketDate,
            @Param("patientId") Long patientId,
            @Param("statuses") Collection<String> statuses
    );

    // Tất cả số vé đã cấp trong ngày theo mã phòng (kể cả vé đã chuyển sang phòng khác)
    @Query("SELECT q.ticketNumber FROM QueueTicket q " +
           "WHERE q.ticketDate = :ticketDate AND q.ticketNumber LIKE CONCAT(:prefix, '%')")
    List<String> findTicketNumbersByDateAndPrefix(
            @Param("ticketDate") LocalDate ticketDate,
            @Param("prefix") String prefix
    );

    List<QueueTicket> findByTicketDateBetween(LocalDate from, LocalDate to);

    long countByTicketDateBetween(LocalDate from, LocalDate to);

    long countByTicketDateBetweenAndStatus(LocalDate from, LocalDate to, String status);

    List<QueueTicket> findByTicketDateBetweenAndStatus(LocalDate from, LocalDate to, String status);

    @Query("SELECT q FROM QueueTicket q " +
           "WHERE q.ticketDate = :today " +
           "AND (:phone IS NOT NULL AND (q.patientPhone = :phone OR (q.patient IS NOT NULL AND q.patient.emergencyContactPhone = :phone))) " +
           "ORDER BY q.id DESC")
    List<QueueTicket> findTodayTicketsByPhone(@Param("today") LocalDate today, @Param("phone") String phone);

    @Query("SELECT q FROM QueueTicket q " +
           "WHERE q.ticketDate = :today " +
           "AND q.patient IS NOT NULL " +
           "AND q.patient.user IS NOT NULL " +
           "AND q.patient.user.username = :username " +
           "ORDER BY q.id DESC")
    List<QueueTicket> findTodayTicketsByUsername(@Param("today") LocalDate today, @Param("username") String username);

    boolean existsByPatientId(Long patientId);

    boolean existsByExaminationRoomId(Long roomId);

    // Các ca khám trực tiếp gần nhất của bác sĩ (không đi làm cận lâm sàng, vì khi đó endTime - startTime
    // gồm cả thời gian chờ kết quả). Dùng để ước lượng thời gian khám một bệnh nhân.
    @Query("SELECT q FROM QueueTicket q " +
           "WHERE q.doctor.id = :doctorId AND q.status = 'COMPLETED' " +
           "AND q.startTime IS NOT NULL AND q.endTime IS NOT NULL " +
           "AND NOT EXISTS (SELECT l.id FROM LabOrder l WHERE l.medicalRecord.queueTicket = q) " +
           "ORDER BY q.ticketDate DESC, q.endTime DESC")
    List<QueueTicket> findRecentDirectConsultations(@Param("doctorId") Long doctorId,
                                                   org.springframework.data.domain.Pageable pageable);

    long countByExaminationRoomIdAndTicketDateBetween(Long roomId, LocalDate from, LocalDate to);

    long countByExaminationRoomIdAndTicketDateBetweenAndStatusIn(
            Long roomId, LocalDate from, LocalDate to, Collection<String> statuses);

    // Số vé đã cấp trong ngày cho một SĐT (mọi trạng thái, kể cả đã huỷ) để chặn lấy số online hàng loạt
    long countByTicketDateAndPatientPhone(LocalDate ticketDate, String patientPhone);

    // Đóng các vé của những ngày trước còn dang dở (bệnh nhân không thể quay lại khám tiếp vé cũ)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QueueTicket q SET q.status = 'CANCELLED' " +
           "WHERE q.ticketDate < :date AND q.status IN :statuses")
    int cancelUnfinishedBefore(@Param("date") LocalDate date, @Param("statuses") Collection<String> statuses);
}

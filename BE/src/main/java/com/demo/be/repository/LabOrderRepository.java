package com.demo.be.repository;

import com.demo.be.model.LabOrder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface LabOrderRepository extends JpaRepository<LabOrder, Long> {

    List<LabOrder> findByMedicalRecordId(Long medicalRecordId);

    @Query("SELECT lo FROM LabOrder lo " +
           "JOIN FETCH lo.labService ls " +
           "LEFT JOIN FETCH ls.category lc " +
           "LEFT JOIN FETCH lo.performer p " +
           "LEFT JOIN FETCH lo.result r " +
           "LEFT JOIN FETCH lo.staffShift ss " +
           "LEFT JOIN FETCH ss.room ssr " +
           "WHERE lo.medicalRecord.id = :recordId " +
           "ORDER BY lo.id ASC")
    List<LabOrder> findByMedicalRecordIdWithDetails(@Param("recordId") Long recordId);

    // Chỉ định phát sinh trong ngày + các chỉ định còn dang dở (chờ làm / đang đo) của những ngày trước
    @Query("SELECT lo FROM LabOrder lo " +
           "JOIN FETCH lo.labService ls " +
           "LEFT JOIN FETCH ls.category lc " +
           "JOIN FETCH lo.medicalRecord mr " +
           "LEFT JOIN FETCH mr.patient pat " +
           "LEFT JOIN FETCH mr.queueTicket qt " +
           "LEFT JOIN FETCH qt.examinationRoom er " +
           "LEFT JOIN FETCH lo.performer p " +
           "LEFT JOIN FETCH lo.result r " +
           "LEFT JOIN FETCH lo.staffShift ss " +
           "LEFT JOIN FETCH ss.room ssr " +
           "WHERE (lo.orderTime >= :from AND lo.orderTime < :to) " +
           "OR lo.status IN ('PENDING', 'PROCESSING') " +
           "ORDER BY lo.orderTime ASC")
    List<LabOrder> findWorklist(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    boolean existsByPerformerId(Long performerId);

    // Huỷ các chỉ định của những ngày trước chưa có kết quả (ca khám của ngày đó đã kết thúc)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LabOrder lo SET lo.status = 'CANCELLED' " +
           "WHERE lo.orderTime < :before AND lo.status IN ('PENDING', 'PROCESSING')")
    int cancelUnfinishedBefore(@Param("before") LocalDateTime before);
}

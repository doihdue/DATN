package com.demo.be.dto.dashboard;

import lombok.*;

/**
 * Độ chính xác của dự đoán thời gian chờ: so số phút dự đoán lúc lấy số với thời gian chờ thực tế tới lúc được gọi.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WaitPredictionAccuracyDto {
    private long sampleCount;            // Số vé đã được gọi và có dự đoán
    private double meanAbsoluteError;    // MAE (phút) của mô hình hiện tại
    private Double baselineMeanAbsoluteError; // MAE (phút) của công thức cũ: số người chờ × thời gian khám cấu hình
    private double meanError;            // Sai số trung bình có dấu (dự đoán - thực tế): > 0 là dự đoán dư
    private int toleranceMinutes;        // Ngưỡng sai số chấp nhận được
    private double withinToleranceRate;  // % vé có |sai số| <= ngưỡng
}

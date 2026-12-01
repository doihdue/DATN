package com.demo.be.security;

import com.demo.be.exception.AppException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Giới hạn số lần gọi endpoint lấy số online (công khai) theo địa chỉ IP,
 * để một script không thể làm đầy hàng đợi bằng vé giả.
 * Cửa sổ trượt, lưu trong bộ nhớ (đủ cho một máy chủ đơn).
 */
@Component
public class SelfCheckInRateLimiter {

    static final int MAX_REQUESTS = 5;
    static final long WINDOW_MILLIS = 10 * 60 * 1000L;
    private static final int CLEANUP_THRESHOLD = 10_000;

    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    public void check(String clientKey) {
        long now = System.currentTimeMillis();
        if (hits.size() > CLEANUP_THRESHOLD) {
            cleanup(now);
        }
        Deque<Long> times = hits.computeIfAbsent(clientKey == null ? "unknown" : clientKey, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() >= WINDOW_MILLIS) {
                times.pollFirst();
            }
            if (times.size() >= MAX_REQUESTS) {
                throw new AppException("Bạn đã lấy số quá nhiều lần trong thời gian ngắn. Vui lòng thử lại sau ít phút "
                        + "hoặc liên hệ quầy tiếp đón.", HttpStatus.TOO_MANY_REQUESTS);
            }
            times.addLast(now);
        }
    }

    private void cleanup(long now) {
        hits.entrySet().removeIf(e -> {
            Deque<Long> times = e.getValue();
            synchronized (times) {
                return times.isEmpty() || now - times.peekLast() >= WINDOW_MILLIS;
            }
        });
    }
}

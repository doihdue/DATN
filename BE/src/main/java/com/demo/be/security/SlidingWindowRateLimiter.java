package com.demo.be.security;

import com.demo.be.exception.AppException;
import org.springframework.http.HttpStatus;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Giới hạn số lần gọi theo khóa (IP hoặc người dùng) bằng cửa sổ trượt.
 * Lưu trong bộ nhớ: đủ cho một máy chủ đơn; chạy nhiều máy chủ thì cần chuyển sang Redis.
 */
public class SlidingWindowRateLimiter {

    private static final int CLEANUP_THRESHOLD = 10_000;

    private final int maxRequests;
    private final long windowMillis;
    private final String rejectMessage;
    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    public SlidingWindowRateLimiter(int maxRequests, long windowMillis, String rejectMessage) {
        this.maxRequests = maxRequests;
        this.windowMillis = windowMillis;
        this.rejectMessage = rejectMessage;
    }

    public void check(String clientKey) {
        long now = System.currentTimeMillis();
        if (hits.size() > CLEANUP_THRESHOLD) {
            cleanup(now);
        }
        Deque<Long> times = hits.computeIfAbsent(clientKey == null ? "unknown" : clientKey, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() >= windowMillis) {
                times.pollFirst();
            }
            if (times.size() >= maxRequests) {
                throw new AppException(rejectMessage, HttpStatus.TOO_MANY_REQUESTS);
            }
            times.addLast(now);
        }
    }

    private void cleanup(long now) {
        hits.entrySet().removeIf(e -> {
            Deque<Long> times = e.getValue();
            synchronized (times) {
                return times.isEmpty() || now - times.peekLast() >= windowMillis;
            }
        });
    }
}

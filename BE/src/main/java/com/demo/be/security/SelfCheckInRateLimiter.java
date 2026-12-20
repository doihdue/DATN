package com.demo.be.security;

import org.springframework.stereotype.Component;

/**
 * Giới hạn số lần gọi endpoint lấy số online (công khai) theo địa chỉ IP,
 * để một script không thể làm đầy hàng đợi bằng vé giả.
 */
@Component
public class SelfCheckInRateLimiter extends SlidingWindowRateLimiter {

    static final int MAX_REQUESTS = 5;
    static final long WINDOW_MILLIS = 10 * 60 * 1000L;

    public SelfCheckInRateLimiter() {
        super(MAX_REQUESTS, WINDOW_MILLIS,
                "Bạn đã lấy số quá nhiều lần trong thời gian ngắn. Vui lòng thử lại sau ít phút "
                        + "hoặc liên hệ quầy tiếp đón.");
    }
}

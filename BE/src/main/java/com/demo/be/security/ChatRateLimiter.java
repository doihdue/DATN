package com.demo.be.security;

import org.springframework.stereotype.Component;

/**
 * Giới hạn số tin nhắn gửi tới trợ lý AI. API chat mở cho khách chưa đăng nhập và mỗi tin nhắn
 * tốn một lượt gọi Gemini, nên cần chặn script spam làm cạn hạn mức API.
 * Hai tầng: chặn gửi dồn dập trong 1 phút, và chặn tổng số tin trong 1 ngày.
 * Khóa: id bệnh nhân nếu đã đăng nhập, ngược lại là địa chỉ IP kết nối.
 */
@Component
public class ChatRateLimiter {

    static final int MAX_PER_MINUTE = 10;
    static final int MAX_PER_DAY = 200;

    private final SlidingWindowRateLimiter perMinute = new SlidingWindowRateLimiter(
            MAX_PER_MINUTE, 60 * 1000L,
            "Bạn đang gửi tin nhắn quá nhanh. Vui lòng đợi khoảng một phút rồi thử lại.");

    private final SlidingWindowRateLimiter perDay = new SlidingWindowRateLimiter(
            MAX_PER_DAY, 24 * 60 * 60 * 1000L,
            "Bạn đã gửi quá nhiều tin nhắn trong hôm nay. Vui lòng thử lại vào ngày mai "
                    + "hoặc gọi tổng đài phòng khám để được hỗ trợ.");

    public void check(String clientKey) {
        perMinute.check(clientKey);
        perDay.check(clientKey);
    }

    public static String keyOf(UserPrincipal user, String remoteAddr) {
        return user != null ? "user:" + user.getId() : "ip:" + remoteAddr;
    }
}

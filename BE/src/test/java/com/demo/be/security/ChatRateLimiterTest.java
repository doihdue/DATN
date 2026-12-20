package com.demo.be.security;

import com.demo.be.exception.AppException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatRateLimiterTest {

    @Test
    void chanKhiGuiQuaNhanh_khongAnhHuongNguoiKhac() {
        ChatRateLimiter limiter = new ChatRateLimiter();
        for (int i = 0; i < ChatRateLimiter.MAX_PER_MINUTE; i++) {
            limiter.check("ip:10.0.0.1");
        }

        assertThatThrownBy(() -> limiter.check("ip:10.0.0.1"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        limiter.check("ip:10.0.0.2");
    }

    @Test
    void khoa_uuTienNguoiDungDaDangNhap() {
        UserPrincipal user = UserPrincipal.builder().id(7L).build();

        assertThat(ChatRateLimiter.keyOf(user, "10.0.0.1")).isEqualTo("user:7");
        assertThat(ChatRateLimiter.keyOf(null, "10.0.0.1")).isEqualTo("ip:10.0.0.1");
    }
}

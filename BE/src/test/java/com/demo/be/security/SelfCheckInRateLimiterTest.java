package com.demo.be.security;

import com.demo.be.exception.AppException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SelfCheckInRateLimiterTest {

    @Test
    void blocksAfterMaxRequestsFromSameIp_butNotOtherIps() {
        SelfCheckInRateLimiter limiter = new SelfCheckInRateLimiter();
        for (int i = 0; i < SelfCheckInRateLimiter.MAX_REQUESTS; i++) {
            limiter.check("10.0.0.1");
        }

        assertThatThrownBy(() -> limiter.check("10.0.0.1"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        limiter.check("10.0.0.2");
    }
}

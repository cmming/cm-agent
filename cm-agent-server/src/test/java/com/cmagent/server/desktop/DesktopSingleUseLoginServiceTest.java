package com.cmagent.server.desktop;

import com.cmagent.server.security.BootstrapAdminProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class DesktopSingleUseLoginServiceTest {

    @Test
    void 票据在有效期内仅能消费一次并在过期后失效() {
        AtomicReference<Instant> current = new AtomicReference<>(Instant.parse("2026-12-07T03:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return current.get();
            }
        };

        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local");
        BootstrapAdminProperties adminProps = new BootstrapAdminProperties(env);
        adminProps.setBootstrapAdminEnabled(true);

        DesktopSingleUseLoginService service = new DesktopSingleUseLoginService(env, adminProps, mutableClock);

        String validTicket = service.issueTicket();
        assertThat(service.consumeTicket(validTicket)).isTrue();
        assertThat(service.consumeTicket(validTicket)).isFalse();

        String expiringTicket = service.issueTicket();
        current.set(current.get().plusSeconds(61));
        assertThat(service.consumeTicket(expiringTicket)).isFalse();
    }
}

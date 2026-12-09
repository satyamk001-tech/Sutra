package com.sutra.contracts.security;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboundUrlValidatorTest {

    @Test
    void blocksRestrictedIpv4Ipv6UlaCgnatAndUserinfoUrls() throws Exception {
        assertThatThrownBy(() -> OutboundUrlValidator.validateHttpTarget("http://user:pass@example.com/hook", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("userinfo");

        assertThatThrownBy(() -> OutboundUrlValidator.validateHttpTarget("http://127.0.0.1:8080/admin", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Blocked restricted/private");

        assertThatThrownBy(() -> OutboundUrlValidator.validateHttpTarget("http://100.64.10.5/internal", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Blocked restricted/private");

        assertThatThrownBy(() -> OutboundUrlValidator.validateHttpTarget("http://169.254.169.254/latest/meta-data", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Blocked restricted/private");

        assertThatThrownBy(() -> OutboundUrlValidator.validateHttpTarget("http://[fd00:ec2::254]/meta", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Blocked restricted/private");

        assertThat(OutboundUrlValidator.isForbiddenTargetAddress(InetAddress.getByName("93.184.216.34"))).isFalse();
        assertThat(OutboundUrlValidator.validateHttpTarget("http://127.0.0.1:8080/hook", true).getHost())
                .isEqualTo("127.0.0.1");
    }
}

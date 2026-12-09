package com.sutra.contracts.security;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Shared SSRF defense validator for outbound HTTP targets.
 * Rejects non-HTTP(S) schemes, embedded userinfo credentials, private/loopback/link-local addresses,
 * CGNAT ({@code 100.64.0.0/10}), benchmarking ({@code 198.18.0.0/15}), documentation ranges,
 * and IPv6 Unique Local Addresses ({@code fc00::/7}) across all resolved DNS records.
 */
public final class OutboundUrlValidator {

    private OutboundUrlValidator() {
    }

    public static URI validateHttpTarget(String rawUrl, boolean allowPrivateNetwork) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalArgumentException("Outbound target URL must not be blank");
        }
        URI uri = URI.create(rawUrl.trim());
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException("Outbound target URL must use http or https");
        }
        if (uri.getUserInfo() != null && !uri.getUserInfo().isEmpty()) {
            throw new IllegalArgumentException("Outbound target URL must not embed userinfo credentials");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Outbound target URL must include a valid host");
        }

        if (!allowPrivateNetwork) {
            InetAddress[] resolved;
            try {
                resolved = InetAddress.getAllByName(host);
            } catch (UnknownHostException ex) {
                throw new IllegalArgumentException("Unable to resolve outbound host: " + host, ex);
            }
            if (resolved.length == 0) {
                throw new IllegalArgumentException("Host resolved to zero addresses: " + host);
            }
            for (InetAddress address : resolved) {
                if (isForbiddenTargetAddress(address)) {
                    throw new IllegalArgumentException(
                            "Blocked restricted/private network target host: " + host);
                }
            }
        }
        return uri;
    }

    public static boolean isForbiddenTargetAddress(InetAddress address) {
        if (address == null) {
            return true;
        }
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] raw = address.getAddress();
        if (address instanceof Inet4Address || raw.length == 4) {
            return isForbiddenIpv4(raw);
        }
        if (address instanceof Inet6Address || raw.length == 16) {
            // fc00::/7 Unique Local IPv6 addresses (including fd00::/8)
            int firstByte = raw[0] & 0xFF;
            if ((firstByte & 0xFE) == 0xFC) {
                return true;
            }
            // ::ffff:0:0/96 IPv4-mapped IPv6 addresses
            boolean ipv4Mapped = true;
            for (int i = 0; i < 10; i++) {
                if (raw[i] != 0) {
                    ipv4Mapped = false;
                    break;
                }
            }
            if (ipv4Mapped && (raw[10] & 0xFF) == 0xFF && (raw[11] & 0xFF) == 0xFF) {
                byte[] v4 = new byte[]{raw[12], raw[13], raw[14], raw[15]};
                return isForbiddenIpv4(v4);
            }
        }
        return false;
    }

    private static boolean isForbiddenIpv4(byte[] raw) {
        int b0 = raw[0] & 0xFF;
        int b1 = raw[1] & 0xFF;
        int b2 = raw[2] & 0xFF;

        if (b0 == 0 || b0 == 10 || b0 == 127) {
            return true;
        }
        // 100.64.0.0/10 Carrier-Grade NAT (RFC 6598)
        if (b0 == 100 && b1 >= 64 && b1 <= 127) {
            return true;
        }
        // 169.254.0.0/16 Link-local / Cloud Metadata
        if (b0 == 169 && b1 == 254) {
            return true;
        }
        // 172.16.0.0/12 Private
        if (b0 == 172 && b1 >= 16 && b1 <= 31) {
            return true;
        }
        // 192.168.0.0/16 Private
        if (b0 == 192 && b1 == 168) {
            return true;
        }
        // 192.0.0.0/24 IETF protocol assignments & 192.0.2.0/24 TEST-NET-1
        if (b0 == 192 && b1 == 0 && (b2 == 0 || b2 == 2)) {
            return true;
        }
        // 198.18.0.0/15 Network benchmark testing
        if (b0 == 198 && (b1 == 18 || b1 == 19)) {
            return true;
        }
        // 198.51.100.0/24 TEST-NET-2 & 203.0.113.0/24 TEST-NET-3
        if ((b0 == 198 && b1 == 51 && b2 == 100) || (b0 == 203 && b1 == 0 && b2 == 113)) {
            return true;
        }
        // 224.0.0.0/4 Multicast & 240.0.0.0/4 Reserved/Broadcast
        return b0 >= 224;
    }
}

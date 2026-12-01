package com.elevata.marketplace.ratelimit.internal;

import jakarta.servlet.http.HttpServletRequest;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 *   Derives the rate-limit key for an anonymous caller.
 *   <p>
 *   Deliberately uses only {@code getRemoteAddr()} and NEVER parses X-Forwarded-For itself:
 *   the header is client-controlled. Behind a reverse proxy, configure the container to resolve the
 *   real client address from trusted proxies only (see SETUP.md), and getRemoteAddr() then returns it.
 *   <p>
 *   IPv6 clients usually own a whole /64, so they are keyed by /64 prefix; otherwise one client
 *   could rotate through 2^64 addresses and never hit a limit.
 */
final class ClientIp {

    private ClientIp() {
    }

    static String of(HttpServletRequest request) {
        String addr = request.getRemoteAddr();
        if (addr == null || addr.isBlank()) {
            return "unknown";
        }
        if (addr.indexOf(':') < 0) {
            return addr;    // ipv4
        }

        int zone = addr.indexOf('%');
        String literal = zone >= 0 ? addr.substring(0, zone) : addr;
        try {
            InetAddress parsed = InetAddress.getByName(literal);
            if (parsed instanceof Inet6Address v6) {
                byte[] b = v6.getAddress();
                return String.format("%02x%02x:%02x%02x:%02x%02x:%02x%02x::/64",
                        b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7]);
            }

            return parsed.getHostAddress();
        } catch (UnknownHostException e) {
            return literal;
        }
    }
}

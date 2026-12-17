package com.searchforge.security.ratelimit;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Matches IP addresses against a set of trusted proxy CIDR ranges.
 *
 * Only IP literals are ever parsed (never hostnames), so attacker-controlled header values
 * can never trigger DNS lookups.
 */
public final class TrustedProxyMatcher {

    private static final Pattern IPV4_LITERAL = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6_LITERAL = Pattern.compile("[0-9a-fA-F:.]*:[0-9a-fA-F:.]*");

    private record Cidr(byte[] network, int prefixLength) {
        boolean contains(byte[] address) {
            if (address.length != network.length) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (address[i] != network[i]) {
                    return false;
                }
            }
            int remainingBits = prefixLength % 8;
            if (remainingBits == 0) {
                return true;
            }
            int mask = (0xFF << (8 - remainingBits)) & 0xFF;
            return (address[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }

    private final List<Cidr> ranges;

    public TrustedProxyMatcher(Collection<String> cidrs) {
        List<Cidr> parsed = new ArrayList<>();
        if (cidrs != null) {
            for (String raw : cidrs) {
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                String value = raw.trim();
                int slash = value.indexOf('/');
                String host = slash >= 0 ? value.substring(0, slash) : value;
                byte[] network = parseLiteral(host);
                if (network == null) {
                    throw new IllegalArgumentException("Invalid trusted proxy address: " + raw);
                }
                int maxPrefix = network.length * 8;
                int prefix = maxPrefix;
                if (slash >= 0) {
                    try {
                        prefix = Integer.parseInt(value.substring(slash + 1));
                    } catch (NumberFormatException ex) {
                        throw new IllegalArgumentException("Invalid trusted proxy prefix: " + raw, ex);
                    }
                }
                if (prefix < 0 || prefix > maxPrefix) {
                    throw new IllegalArgumentException("Invalid trusted proxy prefix: " + raw);
                }
                parsed.add(new Cidr(network, prefix));
            }
        }
        this.ranges = List.copyOf(parsed);
    }

    /**
     * @return true if the given IP literal falls inside any trusted range; false for non-IP input.
     */
    public boolean isTrusted(String ip) {
        byte[] address = parseLiteral(ip);
        if (address == null) {
            return false;
        }
        for (Cidr range : ranges) {
            if (range.contains(address)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Normalizes a forwarded-header token (strips brackets and IPv4 ports) and returns it as an IP literal,
     * or null if it is not a valid IP address.
     */
    public static String normalize(String token) {
        if (token == null) {
            return null;
        }
        String value = token.trim();
        if (value.startsWith("[")) {
            int close = value.indexOf(']');
            value = close > 0 ? value.substring(1, close) : value;
        } else if (value.indexOf(':') > 0 && value.indexOf(':') == value.lastIndexOf(':')) {
            // IPv4 with port, e.g. 203.0.113.7:5678
            value = value.substring(0, value.indexOf(':'));
        }
        return parseLiteral(value) != null ? value : null;
    }

    static byte[] parseLiteral(String host) {
        if (host == null || host.isEmpty()) {
            return null;
        }
        String value = host.trim();
        if (!IPV4_LITERAL.matcher(value).matches() && !IPV6_LITERAL.matcher(value).matches()) {
            return null;
        }
        if (IPV4_LITERAL.matcher(value).matches()) {
            for (String octet : value.split("\\.")) {
                if (Integer.parseInt(octet) > 255) {
                    return null;
                }
            }
        }
        try {
            // Safe: the input is guaranteed to be an IP literal, so no DNS resolution occurs.
            return InetAddress.getByName(value).getAddress();
        } catch (UnknownHostException | SecurityException ex) {
            return null;
        }
    }
}

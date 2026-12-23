package com.benjsicam.blog.gateway.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.function.Predicate;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.util.StringUtils;

/**
 * The address of the client of a request, which rate limits count by, taken from X-Forwarded-For as
 * far as the proxies in front of the gateway can be believed. {@code TRUST_PROXY} says which:
 *
 * <ul>
 *   <li>unset or {@code false}: none, the client is the peer;
 *   <li>{@code true}: every proxy, the client is the first address of the header;
 *   <li>a number: that many hops ({@code 1}: the address the nearest proxy appended);
 *   <li>otherwise a comma-separated list of proxy addresses or CIDRs, or {@code loopback}, {@code
 *       linklocal} and {@code uniquelocal}.
 * </ul>
 *
 * Behind a load balancer this must be set, or every client shares the proxy's limits; and only to
 * proxies that set the header, or clients can pick their own address.
 */
public class ClientAddresses {

    /**
     * The request attribute that holds the client's address once {@link RequestTrackingFilter} has
     * read it.
     */
    public static final String ATTRIBUTE = ClientAddresses.class.getName() + ".address";

    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private final ProxyTrust trust;

    public ClientAddresses(String trustProxy) {
        this.trust = parse(trustProxy == null ? "" : trustProxy.trim());
    }

    /** The client's address that {@link RequestTrackingFilter} read for this request. */
    public static String of(HttpServletRequest request) {
        Object address = request.getAttribute(ATTRIBUTE);
        return address instanceof String text ? text : request.getRemoteAddr();
    }

    /**
     * The client's address: the peer, then each address of X-Forwarded-For from the nearest proxy
     * back, as long as the address before it is a proxy that is trusted.
     */
    public String resolve(HttpServletRequest request) {
        List<String> chain = new ArrayList<>();
        chain.add(request.getRemoteAddr());
        List<String> forwarded = new ArrayList<>();
        Enumeration<String> headers = request.getHeaders(FORWARDED_FOR);
        while (headers.hasMoreElements()) {
            for (String address : headers.nextElement().split(",")) {
                if (StringUtils.hasText(address)) {
                    forwarded.add(address.trim());
                }
            }
        }
        for (int i = forwarded.size() - 1; i >= 0; i--) {
            chain.add(forwarded.get(i));
        }
        for (int hop = 0; hop < chain.size() - 1; hop++) {
            if (!trust.trusts(chain.get(hop), hop)) {
                return chain.get(hop);
            }
        }
        return chain.get(chain.size() - 1);
    }

    private static ProxyTrust parse(String value) {
        if (value.isEmpty() || "false".equals(value)) {
            return (address, hop) -> false;
        }
        if ("true".equals(value)) {
            return (address, hop) -> true;
        }
        if (value.chars().allMatch(Character::isDigit)) {
            int hops = Integer.parseInt(value);
            return (address, hop) -> hop < hops;
        }
        List<Predicate<String>> proxies = new ArrayList<>();
        for (String entry : value.split(",")) {
            String proxy = entry.trim();
            switch (proxy) {
                case "" -> {}
                case "loopback" -> proxies.addAll(matchers("127.0.0.1/8", "::1/128"));
                case "linklocal" -> proxies.addAll(matchers("169.254.0.0/16", "fe80::/10"));
                case "uniquelocal" ->
                        proxies.addAll(
                                matchers(
                                        "10.0.0.0/8",
                                        "172.16.0.0/12",
                                        "192.168.0.0/16",
                                        "fc00::/7"));
                default -> proxies.addAll(matchers(proxy));
            }
        }
        return (address, hop) -> proxies.stream().anyMatch(proxy -> proxy.test(address));
    }

    private static List<Predicate<String>> matchers(String... addresses) {
        List<Predicate<String>> matchers = new ArrayList<>();
        for (String address : addresses) {
            IpAddressMatcher matcher = new IpAddressMatcher(address);
            matchers.add(candidate -> {
                try {
                    return matcher.matches(candidate);
                } catch (IllegalArgumentException e) {
                    // Not an address at all, such as a forged header: not a proxy
                    return false;
                }
            });
        }
        return matchers;
    }

    /**
     * Whether the address at this hop (0: the peer) is a proxy whose X-Forwarded-For can be
     * believed.
     */
    @FunctionalInterface
    private interface ProxyTrust {
        boolean trusts(String address, int hop);
    }
}

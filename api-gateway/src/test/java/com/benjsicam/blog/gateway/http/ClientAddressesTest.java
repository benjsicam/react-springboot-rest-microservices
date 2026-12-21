package com.benjsicam.blog.gateway.http;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientAddressesTest {

    /**
     * A request from a peer, through proxies that appended these addresses to X-Forwarded-For (in
     * two headers).
     */
    private static MockHttpServletRequest request(String peer, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        if (!forwardedFor.isEmpty()) {
            int split = forwardedFor.indexOf(',', forwardedFor.indexOf(',') + 1);
            if (split < 0) {
                request.addHeader("X-Forwarded-For", forwardedFor);
            } else {
                // Proxies may also add a header of their own
                request.addHeader("X-Forwarded-For", forwardedFor.substring(0, split));
                request.addHeader("X-Forwarded-For", forwardedFor.substring(split + 1));
            }
        }
        return request;
    }

    @ParameterizedTest(name = "TRUST_PROXY={0}, peer {1}, X-Forwarded-For {2}: {3}")
    @CsvSource(
            delimiter = '|',
            nullValues = "null",
            value = {
                // Nothing to trust: the peer
                "null        | 10.0.0.9 | 203.0.113.7          | 10.0.0.9",
                "''          | 10.0.0.9 | 203.0.113.7          | 10.0.0.9",
                "false       | 10.0.0.9 | 203.0.113.7          | 10.0.0.9",
                // Every proxy: the first address
                "true        | 10.0.0.9 | 203.0.113.7, 10.0.0.8 | 203.0.113.7",
                "true        | 10.0.0.9 | ''                   | 10.0.0.9",
                // A number of hops
                "1           | 10.0.0.9 | 203.0.113.7, 10.0.0.8 | 10.0.0.8",
                "2           | 10.0.0.9 | 203.0.113.7, 10.0.0.8 | 203.0.113.7",
                "5           | 10.0.0.9 | 203.0.113.7, 10.0.0.8 | 203.0.113.7",
                // Proxies by address or network, up to the first that is not one
                "10.0.0.9    | 10.0.0.9 | 203.0.113.7          | 203.0.113.7",
                "10.0.0.9    | 10.0.0.1 | 203.0.113.7          | 10.0.0.1",
                "10.0.0.0/8  | 10.0.0.9 | 198.51.100.1, 203.0.113.7, 10.0.0.8 | 203.0.113.7",
                "' 10.0.0.9, , 10.0.0.8 ' | 10.0.0.9 | 203.0.113.7, 10.0.0.8 | 203.0.113.7",
                "loopback    | 127.0.0.1 | 203.0.113.7         | 203.0.113.7",
                "loopback    | ::1      | 203.0.113.7          | 203.0.113.7",
                "linklocal   | 169.254.1.1 | 203.0.113.7       | 203.0.113.7",
                "uniquelocal | 192.168.1.1 | 172.16.0.1, 203.0.113.7 | 203.0.113.7",
                "uniquelocal | 203.0.113.9 | 203.0.113.7       | 203.0.113.9",
                // A forged address that is not an address at all is not a proxy
                "loopback    | 127.0.0.1 | 203.0.113.7, not-an-address | not-an-address"
            })
    void resolvesTheClientAsFarAsTheProxiesCanBeBelieved(
            String trustProxy, String peer, String forwardedFor, String client) {
        assertThat(new ClientAddresses(trustProxy).resolve(request(peer, forwardedFor)))
                .isEqualTo(client);
    }

    @org.junit.jupiter.api.Test
    void answersTheAddressReadForTheRequestOrElseThePeer() {
        MockHttpServletRequest request = request("10.0.0.9", "");

        assertThat(ClientAddresses.of(request)).isEqualTo("10.0.0.9");

        request.setAttribute(ClientAddresses.ATTRIBUTE, "203.0.113.7");

        assertThat(ClientAddresses.of(request)).isEqualTo("203.0.113.7");
    }
}

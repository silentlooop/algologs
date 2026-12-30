package com.algologs.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.algologs.config.AnalysisProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientIpResolverTest {

    static ClientIpResolver resolver(int hops) {
        AnalysisProperties props = mock(AnalysisProperties.class);
        when(props.rateLimit()).thenReturn(new AnalysisProperties.RateLimit(20, 300, 3, 30, 60, hops));
        return new ClientIpResolver(props);
    }

    static MockHttpServletRequest request(String remote, String... forwarded) {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr(remote);
        for (String f : forwarded) {
            r.addHeader("X-Forwarded-For", f);
        }
        return r;
    }

    @Test
    void usesRemoteAddressWithoutHeader() {
        assertThat(resolver(1).resolve(request("10.0.0.1"))).isEqualTo("10.0.0.1");
    }

    @Test
    void oneHopTakesRightmostEntrySoClientCannotSpoof() {
        assertThat(resolver(1).resolve(request("10.0.0.1", "1.1.1.1, 203.0.113.5"))).isEqualTo("203.0.113.5");
        assertThat(resolver(1).resolve(request("10.0.0.1", "203.0.113.5"))).isEqualTo("203.0.113.5");
    }

    @Test
    void twoHopsSkipTheInnerProxy() {
        assertThat(resolver(2).resolve(request("10.0.0.1", "1.1.1.1, 203.0.113.5, 10.1.1.1")))
                .isEqualTo("203.0.113.5");
        assertThat(resolver(2).resolve(request("10.0.0.1", "1.1.1.1", "203.0.113.5")))
                .isEqualTo("1.1.1.1");
        assertThat(resolver(5).resolve(request("10.0.0.1", "203.0.113.5"))).isEqualTo("203.0.113.5");
    }

    @Test
    void zeroHopsIgnoresHeader() {
        assertThat(resolver(0).resolve(request("10.0.0.1", "203.0.113.5"))).isEqualTo("10.0.0.1");
    }

    @Test
    void blankEntriesAreIgnoredAndLongValuesTruncated() {
        assertThat(resolver(1).resolve(request("10.0.0.1", " , "))).isEqualTo("10.0.0.1");
        assertThat(resolver(1).resolve(request("10.0.0.1", "x".repeat(100)))).hasSize(45);
    }
}

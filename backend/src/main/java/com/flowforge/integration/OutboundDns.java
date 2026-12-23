package com.flowforge.integration;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.apache.hc.client5.http.DnsResolver;
import org.springframework.stereotype.Component;

@Component
final class OutboundDns implements DnsResolver {
    private final Set<String> developmentHosts;

    OutboundDns(Environment environment, @Value("${APP_INTEGRATION_LOCAL_HTTP_HOSTS:}") String allowed) {
        developmentHosts = environment.acceptsProfiles(Profiles.of("(dev | test) & !prod"))
                ? Arrays.stream(allowed.split(",")).map(String::strip).map(value -> value.toLowerCase(Locale.ROOT))
                        .filter(value -> !value.isBlank()).collect(Collectors.toUnmodifiableSet())
                : Set.of();
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        var addresses = InetAddress.getAllByName(host);
        for (var address : addresses) {
            if (!address.isLoopbackAddress() || !developmentHosts.contains(host.toLowerCase(Locale.ROOT))) {
                requirePublic(address);
            }
        }
        return addresses;
    }

    @Override
    public String resolveCanonicalHostname(String host) {
        return host;
    }

    static void requirePublic(InetAddress address) throws UnknownHostException {
        var bytes = address.getAddress();
        int first = Byte.toUnsignedInt(bytes[0]);
        int second = Byte.toUnsignedInt(bytes[1]);
        boolean allowed;
        if (bytes.length == 4) {
            int third = Byte.toUnsignedInt(bytes[2]);
            allowed = first > 0 && first < 224 && first != 10 && first != 127
                    && !(first == 100 && second >= 64 && second <= 127)
                    && !(first == 169 && second == 254) && !(first == 172 && second >= 16 && second <= 31)
                    && !(first == 192 && (second == 0 || second == 168 || second == 88 && third == 99))
                    && !(first == 198 && (second == 18 || second == 19 || second == 51 && third == 100))
                    && !(first == 203 && second == 0 && third == 113);
        } else {
            // Limit IPv6 to global unicast, excluding transition and special-purpose ranges.
            allowed = (first & 0xe0) == 0x20 && !(first == 0x20 && second == 2)
                    && !(first == 0x20 && second == 1 && (Byte.toUnsignedInt(bytes[2]) <= 1
                            || bytes[2] == 0x0d && bytes[3] == (byte) 0xb8))
                    && !(first == 0x3f && second == 0xff);
        }
        if (!allowed || address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            throw new UnknownHostException("Outbound destination is prohibited.");
        }
    }
}

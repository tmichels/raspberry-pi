package nl.pi.radio.repositories;

import nl.pi.radio.config.RadioProperties;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DnsStationServerDiscoveryTest {

    @Test
    void deduplicatesReverseNamesAndSkipsAddressesWithoutReverseDns() throws Exception {
        InetAddress one = InetAddress.getByAddress(new byte[]{1, 1, 1, 1});
        InetAddress two = InetAddress.getByAddress(new byte[]{1, 1, 1, 2});
        InetAddress three = InetAddress.getByAddress(new byte[]{1, 1, 1, 3});
        DnsLookup lookup = new DnsLookup() {
            @Override
            public InetAddress[] lookup(String hostname) {
                assertEquals("lookup.test", hostname);
                return new InetAddress[]{one, two, three};
            }

            @Override
            public String reverseHostname(InetAddress address) {
                if (address.equals(one)) {
                    return "RADIO.EXAMPLE.TEST.";
                }
                if (address.equals(two)) {
                    return "radio.example.test";
                }
                return address.getHostAddress();
            }
        };
        RadioProperties properties = properties();

        List<String> servers = new DnsStationServerDiscovery(properties, lookup).discover(Duration.ofSeconds(1));

        assertEquals(List.of("radio.example.test"), servers);
    }

    private RadioProperties properties() {
        return new RadioProperties(Duration.ofSeconds(45),
                new RadioProperties.Browser("lookup.test", "test-agent",
                        Duration.ofSeconds(1), Duration.ofSeconds(1)),
                new RadioProperties.Mpv("mpv", java.nio.file.Path.of("/tmp/mpv.sock"), "",
                        Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1)));
    }
}

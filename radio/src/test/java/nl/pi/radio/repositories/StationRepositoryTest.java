package nl.pi.radio.repositories;

import nl.pi.radio.config.RadioBrowserConfig;
import nl.pi.radio.config.RadioProperties;
import nl.pi.radio.models.Station;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.MediaType.APPLICATION_JSON;

class StationRepositoryTest {

    private static final String AGENT = "test-radio-agent/1";

    @Test
    void wiresRepositoryWithConfiguredRadioBrowserClient() {
        new ApplicationContextRunner()
                .withUserConfiguration(RadioBrowserConfig.class, StationRepository.class,
                        DnsStationServerDiscovery.class, SystemDnsLookup.class)
                .withBean(RadioProperties.class, StationRepositoryTest::properties)
                .run(context -> assertThat(context).hasSingleBean(StationRepository.class));
    }

    @Test
    void requestsRequiredHttpsEndpointAndMapsFirstUsableStation() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        String uri = "https://one.example.test/json/stations/search"
                + "?order=random&limit=1&hidebroken=true";
        server.expect(requestTo(uri))
                .andExpect(method(GET))
                .andExpect(header("User-Agent", AGENT))
                .andRespond(withSuccess("""
                        [{"name":"Jazz One","url":"https://fallback.test/","url_resolved":"  https://stream.test/live  ",
                          "votes":17,"geo_lat":52.1,"has_extended_info":true}]
                        """, APPLICATION_JSON));
        StationRepository repository = repository(builder, List.of("one.example.test"));

        Station station = repository.findRandomStation();

        assertThat(station.name()).isEqualTo("Jazz One");
        assertThat(station.url()).isEqualTo("https://fallback.test/");
        assertThat(station.urlResolved()).isEqualTo("  https://stream.test/live  ");
        assertThat(station.votes()).isEqualTo(17);
        assertThat(station.geoLat()).isEqualTo(52.1);
        assertThat(station.hasExtendedInfo()).isTrue();
        server.verify();
    }

    @Test
    void failsOverOnEmptyArrayAndBlankResolvedUrl() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(url("first.example.test")))
                .andRespond(withSuccess("[]", APPLICATION_JSON));
        server.expect(requestTo(url("second.example.test")))
                .andRespond(withSuccess("""
                        [{"name":"unusable","url_resolved":"   ","url":"https://must-not-fallback.test"}]
                        """, APPLICATION_JSON));
        server.expect(requestTo(url("third.example.test")))
                .andRespond(withSuccess("""
                        [{"name":"usable","url_resolved":"https://stream.test"}]
                        """, APPLICATION_JSON));
        StationRepository repository = repository(builder,
                List.of("first.example.test", "second.example.test", "third.example.test"));

        assertThat(repository.findRandomStation().name()).isEqualTo("usable");
        server.verify();
    }

    @Test
    void failsOverOnNetworkHttpAndJsonErrorsAndOnlyTriesEachDiscoveredServerOnce() throws IOException {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(url("one.example.test"))).andRespond(withException(new IOException("offline")));
        server.expect(requestTo(url("two.example.test"))).andRespond(withServerError());
        server.expect(requestTo(url("three.example.test")))
                .andRespond(withSuccess("{invalid-json", APPLICATION_JSON));
        StationRepository repository = repository(builder,
                List.of("one.example.test", "two.example.test", "three.example.test"));

        assertThatThrownBy(repository::findRandomStation)
                .isInstanceOf(StationRepositoryException.class)
                .hasMessageContaining("No Radio Browser server returned");
        server.verify();
    }

    @Test
    void throwsExplicitExceptionWhenNoServersWereDiscovered() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        StationRepository repository = repository(builder, List.of());

        assertThatThrownBy(repository::findRandomStation)
                .isInstanceOf(StationRepositoryException.class)
                .hasMessageContaining("No Radio Browser servers");
        server.verify();
    }

    private StationRepository repository(RestClient.Builder builder, List<String> hosts) {
        return new StationRepository(builder.build(), timeout -> hosts, properties());
    }

    private static RadioProperties properties() {
        return new RadioProperties(Duration.ofSeconds(45),
                new RadioProperties.Browser("discovery.test", AGENT, Duration.ofSeconds(2), Duration.ofSeconds(2)),
                new RadioProperties.Mpv("mpv", Path.of("/tmp/mpv-test.sock"), "",
                        Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(1)));
    }

    private String url(String host) {
        return "https://" + host + "/json/stations/search?order=random&limit=1&hidebroken=true";
    }
}

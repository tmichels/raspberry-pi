package nl.pi.radio.repositories;

import lombok.extern.slf4j.Slf4j;
import nl.pi.radio.config.RadioProperties;
import nl.pi.radio.models.Station;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;

@Repository
@Slf4j
public class StationRepository {

    private static final String SEARCH_PATH = "/json/stations/search";

    private final RestClient restClient;
    private final StationServerDiscovery discovery;
    private final RadioProperties.Browser properties;

    public StationRepository(@Qualifier("radioBrowserRestClient") RestClient restClient,
                             StationServerDiscovery discovery,
                             RadioProperties properties) {
        this.restClient = restClient;
        this.discovery = discovery;
        this.properties = properties.browser();
    }

    public Station findRandomStation() {
        List<String> servers = discovery.discover(properties.discoveryTimeout());
        if (servers == null || servers.isEmpty()) {
            throw new StationRepositoryException("No Radio Browser servers were discovered");
        }

        for (String server : servers) {
            try {
                Station station = requestStation(server);
                if (station != null && station.urlResolved() != null
                        && !station.urlResolved().isBlank()) {
                    return station;
                }
            } catch (RestClientException | IllegalArgumentException exception) {
                log.error("Radio Browser request failed for server {}", server, exception);
            }
        }
        throw new StationRepositoryException("No Radio Browser server returned a usable station");
    }

    private Station requestStation(String server) {
        String uri = UriComponentsBuilder.newInstance()
                .scheme("https")
                .host(server)
                .path(SEARCH_PATH)
                .queryParam("order", "random")
                .queryParam("limit", 1)
                .queryParam("hidebroken", "true")
                .build()
                .toUriString();
        Station[] stations = restClient.get()
                .uri(uri)
                .header("User-Agent", properties.userAgent())
                .retrieve()
                .body(Station[].class);
        return stations == null || stations.length == 0 ? null : stations[0];
    }
}

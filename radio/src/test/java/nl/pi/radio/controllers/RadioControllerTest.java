package nl.pi.radio.controllers;

import nl.pi.radio.models.RadioState;
import nl.pi.radio.models.RadioStatus;
import nl.pi.radio.models.Station;
import nl.pi.radio.services.MpvPlayer;
import nl.pi.radio.services.RadioPlayTimeoutException;
import nl.pi.radio.services.RadioPlaybackException;
import nl.pi.radio.services.RadioService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.config.additional-location=classpath:/custom-radio-stations.yaml")
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RadioControllerTest {

    private static final Set<String> STATION_FIELDS = Set.of(
            "changeUuid", "stationUuid", "serverUuid", "name", "url", "urlResolved", "homepage",
            "favicon", "tags", "country", "countryCode", "iso31662", "state", "language",
            "languageCodes", "votes", "lastChangeTime", "lastChangeTimeIso8601", "codec",
            "bitrate", "hls", "lastCheckOk", "lastCheckTime", "lastCheckTimeIso8601",
            "lastCheckOkTime", "lastCheckOkTimeIso8601", "lastLocalCheckTime",
            "lastLocalCheckTimeIso8601", "clickTimestamp", "clickTimestampIso8601",
            "clickCount", "clickTrend", "sslError", "geoLat", "geoLong", "geoDistance",
            "hasExtendedInfo");

    @Autowired
    private MockMvc mvc;

    private final JsonMapper objectMapper = new JsonMapper();

    @MockitoBean
    private RadioService radioService;

    @MockitoBean
    private MpvPlayer mpvPlayer;

    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> "http://localhost:1/realms/donna/certs");
    }

    @Test
    void stationsReturnsOnlyNamesAndStreamUrlsFromYaml() throws Exception {
        mvc.perform(get("/api/radio/stations").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        [
                          {"name": "Custom Radio", "url": "https://example.test/live.mp3"}
                        ]
                        """, org.springframework.test.json.JsonCompareMode.STRICT));

        verifyNoInteractions(radioService, mpvPlayer);
    }

    @Test
    void playReturnsTheCompleteStationContractAndAnExplicitNullTitle() throws Exception {
        Station station = stationFixture();
        when(radioService.play()).thenReturn(
                new RadioStatus(RadioState.PLAYING, station, null, null, station.urlResolved()));

        String response = mvc.perform(post("/api/radio/play").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PLAYING"))
                .andExpect(jsonPath("$.streamUrl").value(station.urlResolved()))
                .andReturn().getResponse().getContentAsString();

        JsonNode json = objectMapper.readTree(response);
        assertThat(json.has("title")).isTrue();
        assertThat(json.get("title").isNull()).isTrue();
        assertThat(json.has("metadata")).isTrue();
        assertThat(json.get("metadata").isNull()).isTrue();
        assertStationFieldsPresent(json.path("station"));
        assertThat(json.path("station")).isEqualTo(objectMapper.valueToTree(station));
        verify(radioService).play();
    }

    @Test
    void statusReturnsACompleteStatusObject() throws Exception {
        Station station = stationFixture();
        Map<String, String> metadata = Map.of("title", "Live title", "artist", "Live artist");
        when(radioService.status()).thenReturn(
                new RadioStatus(RadioState.PLAYING, station, "Live title", metadata, station.urlResolved()));

        String response = mvc.perform(get("/api/radio/status").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PLAYING"))
                .andExpect(jsonPath("$.title").value("Live title"))
                .andExpect(jsonPath("$.streamUrl").value(station.urlResolved()))
                .andExpect(jsonPath("$.metadata.title").value("Live title"))
                .andExpect(jsonPath("$.metadata.artist").value("Live artist"))
                .andReturn().getResponse().getContentAsString();

        JsonNode json = objectMapper.readTree(response);
        assertStationFieldsPresent(json.path("station"));
        assertThat(json.path("station")).isEqualTo(objectMapper.valueToTree(station));
        verify(radioService).status();
    }

    @Test
    void stopReturnsNoContent() throws Exception {
        mvc.perform(post("/api/radio/stop").with(jwt()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(radioService).stop();
    }

    @Test
    void playAndStopFailuresReturnSanitizedProblemDetails() throws Exception {
        when(radioService.play()).thenThrow(new RadioPlayTimeoutException(
                "Afspeelverzoek heeft de maximale wachttijd overschreden."));
        doThrow(new IllegalStateException("internal stop cause")).when(radioService).stop();

        mvc.perform(post("/api/radio/play").with(jwt()))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Internal Server Error"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value("Afspeelverzoek heeft de maximale wachttijd overschreden."))
                .andExpect(jsonPath("$.instance").value("/api/radio/play"))
                .andExpect(jsonPath("$.station").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("internal"))));

        mvc.perform(post("/api/radio/stop").with(jwt()))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("internal"))));

        when(radioService.status()).thenThrow(new IllegalStateException("internal status cause"));
        mvc.perform(get("/api/radio/status").with(jwt()))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value(
                        "Het radioverzoek kon niet worden uitgevoerd. Controleer de serverlogs."))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("internal status cause"))));
    }

    @Test
    void playUrlPassesTheUrlToTheService() throws Exception {
        String url = "https://icecast.omroep.nl/radio1-bb-mp3";
        when(radioService.playUrl(url)).thenReturn(new RadioStatus(RadioState.PLAYING, null, "Live", null, url));

        mvc.perform(post("/api/radio/play-url").with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + url + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PLAYING"))
                .andExpect(jsonPath("$.station").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.streamUrl").value(url))
                .andExpect(jsonPath("$.title").value("Live"));

        verify(radioService).playUrl(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "{", "null", "{}", "{\"url\":null}", "{\"url\":\"\"}", "{\"url\":\"  \"}",
            "{\"url\":\"radio1-bb-mp3\"}", "{\"url\":\"//icecast.omroep.nl/radio1\"}",
            "{\"url\":\"http:radio1\"}", "{\"url\":\"https:///radio1\"}",
            "{\"url\":\"http://exa mple.test/\"}", "{\"url\":\"/etc/passwd\"}",
            "{\"url\":\"file:///etc/passwd\"}", "{\"url\":\"edl://secret\"}",
            "{\"url\":\"memory://secret\"}", "{\"url\":\"ftp://example.test/secret\"}"
    })
    void playUrlRejectsInvalidInput(String body) throws Exception {
        mvc.perform(post("/api/radio/play-url").with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value(
                        "Geef een JSON-body met een geldige http- of https-URL."));

        verifyNoInteractions(radioService, mpvPlayer);
    }

    @Test
    void playUrlFailureReturnsAProblemDetail() throws Exception {
        when(radioService.playUrl("http://stream.test/live"))
                .thenThrow(new RadioPlaybackException("De stream kon niet worden afgespeeld."));

        mvc.perform(post("/api/radio/play-url").with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"http://stream.test/live\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("De stream kon niet worden afgespeeld."));
    }

    @Test
    void rejectsMissingAndInvalidTokensWithoutCallingTheServiceOrPlayer(CapturedOutput output) throws Exception {
        mvc.perform(post("/api/radio/play")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/radio/play-url")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"http://stream.test/live\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/radio/stop").header("Authorization", "Bearer not-a-valid-jwt"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/radio/stations")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/radio/stations").header("Authorization", "Bearer not-a-valid-jwt"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(radioService, mpvPlayer);
        assertThat(output.getOut()).contains("Incoming request: POST /api/radio/play")
                .contains("Request completed: POST /api/radio/play -> 401 in ");
    }

    @Test
    void servesOpenApiAndSwaggerAssetsWithoutAuthentication() throws Exception {
        String openApi = mvc.perform(get("/radio/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode contract = objectMapper.readTree(openApi);
        assertThat(contract.at("/servers/0/url").asString()).isEqualTo("/");
        JsonNode paths = contract.path("paths");
        assertThat(paths.at("/~1api~1radio~1play/post/responses").has("200")).isTrue();
        assertThat(paths.at("/~1api~1radio~1play/post/responses").has("401")).isTrue();
        assertThat(paths.at("/~1api~1radio~1play/post/responses").has("500")).isTrue();
        assertThat(paths.at("/~1api~1radio~1stop/post/responses").has("204")).isTrue();
        assertThat(paths.at("/~1api~1radio~1stop/post/responses").has("401")).isTrue();
        assertThat(paths.at("/~1api~1radio~1stop/post/responses").has("500")).isTrue();
        assertThat(paths.at("/~1api~1radio~1status/get/responses").has("200")).isTrue();
        assertThat(paths.at("/~1api~1radio~1status/get/responses").has("401")).isTrue();
        assertThat(paths.at("/~1api~1radio~1status/get/responses").has("500")).isTrue();
        JsonNode playUrl = paths.at("/~1api~1radio~1play-url/post");
        assertThat(playUrl.path("responses").propertyNames()).contains("200", "400", "401", "500");
        assertThat(playUrl.at("/requestBody/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/PlayUrlRequest");
        JsonNode stations = paths.at("/~1api~1radio~1stations/get");
        assertThat(stations.path("responses").has("200")).isTrue();
        assertThat(stations.path("responses").has("401")).isTrue();
        JsonNode stationsSchema = stations.at("/responses/200/content/application~1json/schema");
        assertThat(stationsSchema.path("type").asString()).isEqualTo("array");
        assertThat(stationsSchema.at("/items/$ref").asString())
                .isEqualTo("#/components/schemas/RadioStation");
        assertThat(contract.at("/security/0/bearerAuth").isArray()).isTrue();
        JsonNode schemas = contract.path("components").path("schemas");
        JsonNode radioStation = schemas.path("RadioStation").path("properties");
        assertThat(radioStation.size()).isEqualTo(2);
        assertThat(radioStation.path("name").path("type").asString()).isEqualTo("string");
        assertThat(radioStation.path("url").path("type").asString()).isEqualTo("string");
        JsonNode radioStatus = schemas.path("RadioStatus").path("properties");
        assertThat(radioStatus.has("state")).isTrue();
        assertThat(radioStatus.has("station")).isTrue();
        assertThat(radioStatus.has("title")).isTrue();
        assertThat(radioStatus.has("metadata")).isTrue();
        assertThat(radioStatus.has("streamUrl")).isTrue();
        JsonNode stationSchema = schemas.path("Station").path("properties");
        STATION_FIELDS.forEach(field -> assertThat(stationSchema.has(field)).as(field).isTrue());
        assertThat(contract.at("/components/securitySchemes/bearerAuth/scheme").asString())
                .isEqualTo("bearer");
        mvc.perform(get("/radio/v3/api-docs.yaml")).andExpect(status().isOk());
        mvc.perform(get("/radio/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/radio/swagger-ui.html")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "example.test")
                        .header("X-Forwarded-Port", "443"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/radio/swagger-ui/index.html"));
        mvc.perform(get("/radio/swagger-ui/index.html")).andExpect(status().isOk());
        mvc.perform(get("/radio/swagger-ui/swagger-initializer.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/radio/v3/api-docs/swagger-config")));
        mvc.perform(get("/radio/v3/api-docs/swagger-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("/radio/v3/api-docs"));

        verifyNoInteractions(radioService, mpvPlayer);
    }

    private Station stationFixture() throws Exception {
        try (InputStream input = getClass().getResourceAsStream("/radio-browser-station.json")) {
            return objectMapper.readValue(input, Station.class);
        }
    }

    private static void assertStationFieldsPresent(JsonNode station) {
        assertThat(station.size()).isEqualTo(STATION_FIELDS.size());
        STATION_FIELDS.forEach(field -> assertThat(station.has(field)).as(field).isTrue());
    }
}

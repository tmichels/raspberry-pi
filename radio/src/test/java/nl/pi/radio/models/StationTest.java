package nl.pi.radio.models;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.lang.reflect.RecordComponent;

import static org.junit.jupiter.api.Assertions.*;

class StationTest {

    private final JsonMapper mapper = new JsonMapper();

    @Test
    void readsEveryRadioBrowserFieldAndSerializesInCamelCase() throws Exception {
        Station station;
        try (InputStream fixture = getClass().getResourceAsStream("/radio-browser-station.json")) {
            assertNotNull(fixture);
            station = mapper.readValue(fixture, Station.class);
        }

        assertEquals(new Station(
                "change-123", "station-456", "server-789", "Voorbeeldradio",
                "https://example.test/stream", "https://stream.example.test/live",
                "https://example.test", null, "jazz,nieuws", "Nederland", "NL", "NL-NH",
                "Noord-Holland", "Dutch", "nl", 123, "2026-01-02 03:04:05",
                "2026-01-02T03:04:05Z", "MP3", 192, 0, 1, "2026-02-03 04:05:06",
                "2026-02-03T04:05:06Z", "2026-03-04 05:06:07", "2026-03-04T05:06:07Z",
                "2026-04-05 06:07:08", "2026-04-05T06:07:08Z", "2026-05-06 07:08:09",
                "2026-05-06T07:08:09Z", 456, -7, 0, 52.3676, 4.9041, null, true
        ), station);

        JsonNode json = mapper.valueToTree(station);
        assertEquals(Station.class.getRecordComponents().length, json.size());
        for (RecordComponent component : Station.class.getRecordComponents()) {
            assertTrue(json.has(component.getName()), component.getName());
        }
        assertFalse(json.has("url_resolved"));
        assertTrue(json.get("favicon").isNull());
        assertTrue(json.get("votes").isIntegralNumber());
        assertTrue(json.get("geoLat").isFloatingPointNumber());
        assertTrue(json.get("hasExtendedInfo").isBoolean());
        assertEquals("https://stream.example.test/live", json.get("urlResolved").asString());
    }

    @Test
    void keepsMissingAndExplicitNullValuesAsNull() throws Exception {
        Station station = mapper.readValue("""
                {"name": null, "votes": null, "geo_lat": null, "has_extended_info": null}
                """, Station.class);

        for (RecordComponent component : Station.class.getRecordComponents()) {
            assertNull(component.getAccessor().invoke(station), component.getName());
        }
    }

    @Test
    void keepsZeroFalseAndEmptyValues() {
        Station station = mapper.readValue("""
                {"name":"","votes":0,"geo_lat":0.0,"geo_long":-1.25,
                 "geo_distance":12.5,"has_extended_info":false}
                """, Station.class);

        assertEquals("", station.name());
        assertEquals(0, station.votes());
        assertEquals(0.0, station.geoLat());
        assertEquals(-1.25, station.geoLong());
        assertEquals(12.5, station.geoDistance());
        assertEquals(false, station.hasExtendedInfo());
    }
}

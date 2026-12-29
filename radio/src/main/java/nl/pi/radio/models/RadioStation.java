package nl.pi.radio.models;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Geconfigureerd radiostation met een direct beluisterbare livestream.")
public record RadioStation(
        @Schema(description = "Naam van het station.") String name,
        @Schema(description = "Directe URL van de livestream.") String url
) {
}

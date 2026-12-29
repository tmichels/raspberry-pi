package nl.pi.radio.models;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

@Schema(description = "Actuele status van de radio. title en metadata zijn null als ze niet beschikbaar zijn.")
public record RadioStatus(
        @Schema(description = "Huidige afspeelstatus.")
        RadioState state,
        @Schema(description = "Huidig station; null wanneer nog geen station is gekozen.")
        Station station,
        @Schema(description = "Actuele programmatitel; null als die niet beschikbaar is.", nullable = true)
        String title,
        @Schema(description = "Actuele mpv-streammetadata; null als deze niet beschikbaar is.", nullable = true)
        Map<String, String> metadata,
        @Schema(description = "Actuele stream-URL; null wanneer geen stream is gekozen.", nullable = true)
        String streamUrl
) {
}

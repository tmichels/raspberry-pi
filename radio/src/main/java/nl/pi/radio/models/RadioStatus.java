package nl.pi.radio.models;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Actuele status van de radio. title is null als geen actuele titel beschikbaar is.")
public record RadioStatus(
        @Schema(description = "Huidige afspeelstatus.")
        RadioState state,
        @Schema(description = "Huidig station; null wanneer nog geen station is gekozen.")
        Station station,
        @Schema(description = "Actuele programmatitel; null als die niet beschikbaar is.", nullable = true)
        String title
) {
}

package nl.pi.radio.controllers;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import nl.pi.radio.config.RadioStationsProperties;
import nl.pi.radio.models.PlayUrlRequest;
import nl.pi.radio.models.RadioStation;
import nl.pi.radio.models.RadioStatus;
import nl.pi.radio.services.RadioService;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/radio")
@ApiResponse(responseCode = "401", description = "Access token ontbreekt of is ongeldig.",
        content = @Content)
public class RadioController {

    private final RadioService radioService;
    private final RadioStationsProperties radioStationsProperties;

    public RadioController(RadioService radioService, RadioStationsProperties radioStationsProperties) {
        this.radioService = radioService;
        this.radioStationsProperties = radioStationsProperties;
    }

    @GetMapping("/stations")
    @Operation(summary = "Bekijk de geconfigureerde radiostations",
            description = "Geeft per station de naam en de directe livestream-URL uit de configuratie terug.")
    @ApiResponse(responseCode = "200", description = "De geconfigureerde stations.",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    array = @ArraySchema(schema = @Schema(implementation = RadioStation.class))))
    public List<RadioStation> stations() {
        return radioStationsProperties.stations();
    }

    @PostMapping("/play")
    @Operation(summary = "Speel een willekeurig radiostation af",
            description = "Probeert willekeurige stations tot een station speelt of de totale tijdslimiet is bereikt. "
                    + "De response bevat alle Radio Browser-stationvelden; title is null als mpv geen titel levert.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Een station speelt.",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = RadioStatus.class))),
            @ApiResponse(responseCode = "500", description = "Afspelen is mislukt of de tijdslimiet is bereikt.",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    })
    public RadioStatus play() {
        return radioService.play();
    }

    @PostMapping("/play-url")
    @Operation(summary = "Speel een directe stream-URL af",
            description = "Probeert de aangeleverde http(s)-URL eenmalig af te spelen. "
                    + "station is null in de response en in de status.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "De stream speelt.",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = RadioStatus.class))),
            @ApiResponse(responseCode = "400", description = "De body ontbreekt of de URL is ongeldig.",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class))),
            @ApiResponse(responseCode = "500", description = "De stream kon niet worden afgespeeld.",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    })
    public RadioStatus playUrl(@RequestBody PlayUrlRequest request) {
        return radioService.playUrl(request.url());
    }

    @PostMapping("/stop")
    @Operation(summary = "Stop de radio",
            description = "Stopt het afspelen. Stoppen wanneer niets speelt is toegestaan.")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Het afspelen is gestopt.", content = @Content),
            @ApiResponse(responseCode = "500", description = "Stoppen kon niet worden bevestigd.",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    })
    public ResponseEntity<Void> stop() {
        radioService.stop();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/status")
    @Operation(summary = "Bekijk de radio-afspeelstatus",
            description = "Bij PLAYING wordt de actuele programmatitel opnieuw bij mpv opgevraagd.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "De actuele status met alle stationvelden.",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = RadioStatus.class))),
            @ApiResponse(responseCode = "500", description = "De actuele status kon niet worden opgehaald.",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    })
    public RadioStatus status() {
        return radioService.status();
    }
}

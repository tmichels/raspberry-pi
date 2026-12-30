package nl.pi.controllers;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import lombok.RequiredArgsConstructor;
import nl.pi.services.CommandService;
import nl.pi.services.CommandResult;
import nl.pi.services.journal.JournalStreamService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@ApiResponses({
        @ApiResponse(responseCode = "200",
                description = "Commando afgerond; ook een niet-nul exitcode geeft HTTP 200.",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                        schema = @Schema(implementation = CommandResult.class))),
        @ApiResponse(responseCode = "401", description = "Access token ontbreekt of is ongeldig; geen uitvoering.",
                content = @Content),
        @ApiResponse(responseCode = "415", description = "Content-Type is niet application/json.",
                content = @Content),
        @ApiResponse(responseCode = "500", description = "Uitvoeringsfout of time-out; zie de serverlogs.",
                content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
})
public class CommandController {

    private static final String TOUCH_COMMAND = "touch \"$(date \"+%F %T\")\"";

    private final CommandService commandService;
    private final JournalStreamService journalStreamService;

    @PostMapping(value = "/commands/touch", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Maak een bestand met de huidige datum en tijd als naam",
            description = "Werkt in de ingestelde werkmap. Een bestaand bestand met dezelfde naam wordt bijgewerkt.",
            requestBody = @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(type = "object"), examples = @ExampleObject(value = "{}"))))
    public CommandResult touch() {
        return commandService.execute(TOUCH_COMMAND);
    }

    @GetMapping(value = "/backend/journal/button-listener", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Volg de journalregels van de button-listener",
            description = "Begint met de laatste 100 regels. Events heten start, line, exit of error.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "SSE-stream met journalregels.",
                    content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE)),
            @ApiResponse(responseCode = "503", description = "Het maximum aantal streams is bereikt.",
                    content = @Content)
    })
    public ResponseEntity<SseEmitter> buttonListenerJournal() {
        return journalResponse(journalStreamService.streamButtonListenerLog());
    }

    @GetMapping(value = "/backend/journal/cd-rip", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Volg de journalregels van cd-rip.service",
            description = "Begint met de laatste 100 regels. Events heten start, line, exit of error.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "SSE-stream met journalregels.",
                    content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE)),
            @ApiResponse(responseCode = "503", description = "Het maximum aantal streams is bereikt.",
                    content = @Content)
    })
    public ResponseEntity<SseEmitter> cdRipJournal() {
        return journalResponse(journalStreamService.streamCdRipLog());
    }

    private ResponseEntity<SseEmitter> journalResponse(SseEmitter emitter) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }
}

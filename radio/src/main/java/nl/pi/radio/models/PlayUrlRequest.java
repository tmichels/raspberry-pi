package nl.pi.radio.models;

import io.swagger.v3.oas.annotations.media.Schema;

import java.net.URI;

@Schema(description = "Verzoek om een directe stream af te spelen.")
public record PlayUrlRequest(
        @Schema(description = "Absolute http- of https-URL van de stream.",
                example = "https://icecast.omroep.nl/radio1-bb-mp3",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String url
) {

    /**
     * Laat alleen http(s) toe, zodat mpv geen lokale bestanden of andere protocollen opent.
     */
    public PlayUrlRequest {
        if (url == null || !isHttpUrl(URI.create(url))) {
            throw new IllegalArgumentException("Ongeldige stream-URL.");
        }
    }

    private static boolean isHttpUrl(URI uri) {
        return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null;
    }
}

package nl.pi.radio.models;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Radiostation zoals Radio Browser het levert. Leest de snake_case-velden van
 * Radio Browser in via {@link JsonAlias} en serialiseert in camelCase.
 */
public record Station(
        @Schema(description = "Radio Browser changeuuid.")
        @JsonAlias("changeuuid") String changeUuid,
        @Schema(description = "Unieke Radio Browser-stationidentificatie.")
        @JsonAlias("stationuuid") String stationUuid,
        @Schema(description = "Radio Browser-serveridentificatie.")
        @JsonAlias("serveruuid") String serverUuid,
        @Schema(description = "Naam van het station.")
        String name,
        @Schema(description = "Oorspronkelijke stream-URL.")
        String url,
        @Schema(description = "Opgeloste stream-URL die door de speler wordt gebruikt.")
        @JsonAlias("url_resolved") String urlResolved,
        @Schema(description = "Homepage van het station.")
        String homepage,
        @Schema(description = "URL van het favicon.")
        String favicon,
        @Schema(description = "Tags van het station.")
        String tags,
        @Schema(description = "Land.")
        String country,
        @Schema(description = "Landcode.")
        @JsonAlias("countrycode") String countryCode,
        @Schema(description = "ISO 3166-2-regiocode.")
        @JsonAlias("iso_3166_2") String iso31662,
        @Schema(description = "Deelstaat of regio.")
        String state,
        @Schema(description = "Taal of talen.")
        String language,
        @Schema(description = "Taalcodes.")
        @JsonAlias("languagecodes") String languageCodes,
        @Schema(description = "Aantal stemmen.")
        Integer votes,
        @Schema(description = "Laatste wijzigingstijd als tekst.")
        @JsonAlias("lastchangetime") String lastChangeTime,
        @Schema(description = "Laatste wijzigingstijd in ISO 8601.")
        @JsonAlias("lastchangetime_iso8601") String lastChangeTimeIso8601,
        @Schema(description = "Audio-codec.")
        String codec,
        @Schema(description = "Bitrate in kbit/s.")
        Integer bitrate,
        @Schema(description = "Of HLS wordt gebruikt (0 of 1).")
        Integer hls,
        @Schema(description = "Of de laatste controle succesvol was (0 of 1).")
        @JsonAlias("lastcheckok") Integer lastCheckOk,
        @Schema(description = "Tijd van de laatste controle als tekst.")
        @JsonAlias("lastchecktime") String lastCheckTime,
        @Schema(description = "Tijd van de laatste controle in ISO 8601.")
        @JsonAlias("lastchecktime_iso8601") String lastCheckTimeIso8601,
        @Schema(description = "Tijd van de laatste succesvolle controle als tekst.")
        @JsonAlias("lastcheckoktime") String lastCheckOkTime,
        @Schema(description = "Tijd van de laatste succesvolle controle in ISO 8601.")
        @JsonAlias("lastcheckoktime_iso8601") String lastCheckOkTimeIso8601,
        @Schema(description = "Tijd van de laatste lokale controle als tekst.")
        @JsonAlias("lastlocalchecktime") String lastLocalCheckTime,
        @Schema(description = "Tijd van de laatste lokale controle in ISO 8601.")
        @JsonAlias("lastlocalchecktime_iso8601") String lastLocalCheckTimeIso8601,
        @Schema(description = "Tijdstip van de laatste klik als tekst.")
        @JsonAlias("clicktimestamp") String clickTimestamp,
        @Schema(description = "Tijdstip van de laatste klik in ISO 8601.")
        @JsonAlias("clicktimestamp_iso8601") String clickTimestampIso8601,
        @Schema(description = "Totaal aantal klikken.")
        @JsonAlias("clickcount") Integer clickCount,
        @Schema(description = "Kliktrend.")
        @JsonAlias("clicktrend") Integer clickTrend,
        @Schema(description = "Of er een SSL-fout is (0 of 1).")
        @JsonAlias("ssl_error") Integer sslError,
        @Schema(description = "Geografische breedtegraad.")
        @JsonAlias("geo_lat") Double geoLat,
        @Schema(description = "Geografische lengtegraad.")
        @JsonAlias("geo_long") Double geoLong,
        @Schema(description = "Geografische afstand.")
        @JsonAlias("geo_distance") Double geoDistance,
        @Schema(description = "Of uitgebreide informatie beschikbaar is.")
        @JsonAlias("has_extended_info") Boolean hasExtendedInfo
) {
}

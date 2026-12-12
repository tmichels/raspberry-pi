package nl.pi.radio.models;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * Radiostation zoals Radio Browser het levert. Leest de snake_case-velden van
 * Radio Browser in via {@link JsonAlias} en serialiseert in camelCase.
 */
public record Station(
        @JsonAlias("changeuuid") String changeUuid,
        @JsonAlias("stationuuid") String stationUuid,
        @JsonAlias("serveruuid") String serverUuid,
        String name,
        String url,
        @JsonAlias("url_resolved") String urlResolved,
        String homepage,
        String favicon,
        String tags,
        String country,
        @JsonAlias("countrycode") String countryCode,
        @JsonAlias("iso_3166_2") String iso31662,
        String state,
        String language,
        @JsonAlias("languagecodes") String languageCodes,
        Integer votes,
        @JsonAlias("lastchangetime") String lastChangeTime,
        @JsonAlias("lastchangetime_iso8601") String lastChangeTimeIso8601,
        String codec,
        Integer bitrate,
        Integer hls,
        @JsonAlias("lastcheckok") Integer lastCheckOk,
        @JsonAlias("lastchecktime") String lastCheckTime,
        @JsonAlias("lastchecktime_iso8601") String lastCheckTimeIso8601,
        @JsonAlias("lastcheckoktime") String lastCheckOkTime,
        @JsonAlias("lastcheckoktime_iso8601") String lastCheckOkTimeIso8601,
        @JsonAlias("lastlocalchecktime") String lastLocalCheckTime,
        @JsonAlias("lastlocalchecktime_iso8601") String lastLocalCheckTimeIso8601,
        @JsonAlias("clicktimestamp") String clickTimestamp,
        @JsonAlias("clicktimestamp_iso8601") String clickTimestampIso8601,
        @JsonAlias("clickcount") Integer clickCount,
        @JsonAlias("clicktrend") Integer clickTrend,
        @JsonAlias("ssl_error") Integer sslError,
        @JsonAlias("geo_lat") Double geoLat,
        @JsonAlias("geo_long") Double geoLong,
        @JsonAlias("geo_distance") Double geoDistance,
        @JsonAlias("has_extended_info") Boolean hasExtendedInfo
) {
}

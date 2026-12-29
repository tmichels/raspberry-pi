package nl.pi.radio.services;

import lombok.extern.slf4j.Slf4j;
import nl.pi.radio.config.RadioProperties;
import nl.pi.radio.models.RadioState;
import nl.pi.radio.models.RadioStatus;
import nl.pi.radio.models.Station;
import nl.pi.radio.repositories.StationRepository;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
@Slf4j
public class RadioService {

    private static final String PLAY_TIMEOUT_MESSAGE =
            "Afspeelverzoek heeft de maximale wachttijd overschreden.";
    private static final String PLAY_URL_FAILED_MESSAGE = "De stream kon niet worden afgespeeld.";

    private final StationRepository stationRepository;
    private final MpvPlayer mpvPlayer;
    private final RadioProperties properties;

    private RadioState state = RadioState.STOPPED;
    private Station currentStation;
    private String directStreamUrl;

    public RadioService(StationRepository stationRepository,
                        MpvPlayer mpvPlayer,
                        RadioProperties properties) {
        this.stationRepository = stationRepository;
        this.mpvPlayer = mpvPlayer;
        this.properties = properties;
    }

    public RadioStatus play() {
        state = RadioState.LOADING;
        currentStation = null;
        directStreamUrl = null;
        long deadline = System.nanoTime() + properties.playTimeout().toNanos();
        int attempt = 0;
        log.info("Starting radio playback; timeout={}", properties.playTimeout());

        while (System.nanoTime() < deadline) {
            attempt++;
            try {
                log.info("Playback attempt {}: finding a random station", attempt);
                Station station = stationRepository.findRandomStation();
                currentStation = station;
                log.info("Playback attempt {}: station={} | {} {} | homepage={} | stream={}",
                        attempt, station.name(), station.countryCode(),
                        station.languageCodes(), station.homepage(), station.urlResolved());

                if (mpvPlayer.play(station.urlResolved()) == RadioState.PLAYING) {
                    state = RadioState.PLAYING;
                    log.info("Playback started on attempt {}: station={}", attempt, station.name());
                    return currentStatus();
                }
                log.warn("Playback attempt {}: station={} did not start; trying the next station",
                        attempt, station.name());
            } catch (RuntimeException exception) {
                log.warn("Playback attempt {} failed; trying the next station", attempt, exception);
            }
        }

        state = RadioState.STOPPED;
        currentStation = null;
        log.warn("Radio playback timed out after {} attempts; timeout={}", attempt, properties.playTimeout());
        throw new RadioPlayTimeoutException(PLAY_TIMEOUT_MESSAGE);
    }

    public RadioStatus playUrl(String url) {
        state = RadioState.LOADING;
        currentStation = null;
        directStreamUrl = url;
        RadioState result = RadioState.STOPPED;
        try {
            result = mpvPlayer.play(url);
        } finally {
            state = result;
            if (result != RadioState.PLAYING) {
                directStreamUrl = null;
            }
        }
        if (result != RadioState.PLAYING) {
            throw new RadioPlaybackException(PLAY_URL_FAILED_MESSAGE);
        }
        return currentStatus();
    }

    public void stop() {
        log.info("Stopping radio playback");
        mpvPlayer.stop();
        state = RadioState.STOPPED;
        currentStation = null;
        directStreamUrl = null;
        log.info("Radio playback stopped");
    }

    public RadioStatus status() {
        return currentStatus();
    }

    private RadioStatus currentStatus() {
        String title = state == RadioState.PLAYING ? mpvPlayer.mediaTitle() : null;
        Map<String, String> metadata = state == RadioState.PLAYING ? mpvPlayer.metadata() : null;
        String streamUrl = currentStation != null ? currentStation.urlResolved() : directStreamUrl;
        return new RadioStatus(state, currentStation, title, metadata, streamUrl);
    }
}

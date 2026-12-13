package nl.pi.radio.services;

import lombok.extern.slf4j.Slf4j;
import nl.pi.radio.config.RadioProperties;
import nl.pi.radio.models.RadioState;
import nl.pi.radio.models.RadioStatus;
import nl.pi.radio.models.Station;
import nl.pi.radio.repositories.StationRepository;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class RadioService {

    private static final String PLAY_TIMEOUT_MESSAGE =
            "Afspeelverzoek heeft de maximale wachttijd overschreden.";

    private final StationRepository stationRepository;
    private final MpvPlayer mpvPlayer;
    private final RadioProperties properties;

    private RadioState state = RadioState.STOPPED;
    private Station currentStation;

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
        long deadline = System.nanoTime() + properties.playTimeout().toNanos();

        while (System.nanoTime() < deadline) {
            try {
                Station station = stationRepository.findRandomStation();
                currentStation = station;
                log.info("{} | {} {} | {}", station.name(), station.countryCode(),
                        station.languageCodes(), station.homepage());

                if (mpvPlayer.play(station.urlResolved())) {
                    state = RadioState.PLAYING;
                    return currentStatus();
                }
                log.warn("Station playback did not start; trying the next station");
            } catch (RuntimeException exception) {
                log.warn("Radio playback attempt failed; trying the next station", exception);
            }
        }

        state = RadioState.STOPPED;
        currentStation = null;
        throw new RadioPlayTimeoutException(PLAY_TIMEOUT_MESSAGE);
    }

    public void stop() {
        mpvPlayer.stop();
        state = RadioState.STOPPED;
        currentStation = null;
    }

    public RadioStatus status() {
        return currentStatus();
    }

    private RadioStatus currentStatus() {
        String title = state == RadioState.PLAYING ? mpvPlayer.mediaTitle() : null;
        return new RadioStatus(state, currentStation, title);
    }
}

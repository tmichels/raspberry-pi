package nl.pi.radio.services;

import nl.pi.radio.config.RadioProperties;
import nl.pi.radio.models.RadioState;
import nl.pi.radio.models.RadioStatus;
import nl.pi.radio.models.Station;
import nl.pi.radio.repositories.StationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class RadioServiceTest {

    private static final String STREAM_URL = "https://icecast.omroep.nl/radio1-bb-mp3";

    private final StationRepository stationRepository = mock(StationRepository.class);
    private final MpvPlayer mpvPlayer = mock(MpvPlayer.class);
    private RadioService radioService;

    @BeforeEach
    void setUp() {
        radioService = new RadioService(stationRepository, mpvPlayer, properties(Duration.ofSeconds(1)));
    }

    @Test
    void playsTheFirstStationAndReturnsItsCurrentTitle() {
        Station station = station("First station");
        when(stationRepository.findRandomStation()).thenReturn(station);
        when(mpvPlayer.play(station.urlResolved())).thenReturn(RadioState.PLAYING);
        when(mpvPlayer.mediaTitle()).thenReturn("Live title");
        Map<String, String> metadata = Map.of("artist", "Live artist");
        when(mpvPlayer.metadata()).thenReturn(metadata);

        RadioStatus result = radioService.play();

        assertThat(result).isEqualTo(new RadioStatus(
                RadioState.PLAYING, station, "Live title", metadata, station.urlResolved()));
        InOrder order = inOrder(stationRepository, mpvPlayer);
        order.verify(stationRepository).findRandomStation();
        order.verify(mpvPlayer).play(station.urlResolved());
        order.verify(mpvPlayer).mediaTitle();
        order.verify(mpvPlayer).metadata();
        assertThat(radioService.status()).isEqualTo(result);
    }

    @Test
    void triesAnotherStationAfterAPlaybackFailure() {
        Station first = station("First station");
        Station second = station("Second station");
        when(stationRepository.findRandomStation()).thenReturn(first, second);
        when(mpvPlayer.play(first.urlResolved())).thenReturn(RadioState.STOPPED);
        when(mpvPlayer.play(second.urlResolved())).thenReturn(RadioState.PLAYING);
        when(mpvPlayer.mediaTitle()).thenReturn(null);

        RadioStatus result = radioService.play();

        assertThat(result.state()).isEqualTo(RadioState.PLAYING);
        assertThat(result.station()).isEqualTo(second);
        assertThat(result.title()).isNull();
        verify(mpvPlayer).play(first.urlResolved());
        verify(mpvPlayer).play(second.urlResolved());
    }

    @Test
    void triesAnotherStationAfterAnExceptionDuringAnAttempt(CapturedOutput output) {
        Station second = station("Second station");
        when(stationRepository.findRandomStation())
                .thenThrow(new IllegalStateException("Radio Browser unavailable"))
                .thenReturn(second);
        when(mpvPlayer.play(second.urlResolved())).thenReturn(RadioState.PLAYING);

        RadioStatus result = radioService.play();

        assertThat(result.state()).isEqualTo(RadioState.PLAYING);
        assertThat(result.station()).isEqualTo(second);
        assertThat(output.getOut()).contains("Playback attempt 1 failed; trying the next station")
                .contains("java.lang.IllegalStateException: Radio Browser unavailable")
                .contains("Playback started on attempt 2: station=Second station");
    }

    @Test
    void recordsLoadingStateWhileFindingAStation() {
        Station station = station("Station during load");
        when(stationRepository.findRandomStation()).thenAnswer(invocation -> {
            assertThat(radioService.status())
                    .isEqualTo(new RadioStatus(RadioState.LOADING, null, null, null, null));
            verify(mpvPlayer, never()).mediaTitle();
            verify(mpvPlayer, never()).metadata();
            return station;
        });
        when(mpvPlayer.play(station.urlResolved())).thenAnswer(invocation -> {
            assertThat(radioService.status())
                    .isEqualTo(new RadioStatus(RadioState.LOADING, station, null, null, station.urlResolved()));
            verify(mpvPlayer, never()).mediaTitle();
            verify(mpvPlayer, never()).metadata();
            return RadioState.PLAYING;
        });

        assertThat(radioService.play().state()).isEqualTo(RadioState.PLAYING);
    }

    @Test
    void stopsAfterTheTotalTimeoutAndClearsTheCurrentStation() {
        Station station = station("Slow attempt");
        when(stationRepository.findRandomStation()).thenAnswer(invocation -> {
            Thread.sleep(40);
            return station;
        });
        when(mpvPlayer.play(station.urlResolved())).thenReturn(RadioState.STOPPED);
        radioService = new RadioService(stationRepository, mpvPlayer, properties(Duration.ofMillis(20)));

        assertThatThrownBy(radioService::play)
                .isInstanceOf(RadioPlayTimeoutException.class)
                .hasMessage("Afspeelverzoek heeft de maximale wachttijd overschreden.");

        assertThat(radioService.status()).isEqualTo(new RadioStatus(RadioState.STOPPED, null, null, null, null));
        verify(stationRepository).findRandomStation();
        verify(mpvPlayer).play(station.urlResolved());
        verify(mpvPlayer, never()).mediaTitle();
    }

    @Test
    void statusDoesNotRequestATitleWhenStopped() {
        assertThat(radioService.status()).isEqualTo(new RadioStatus(RadioState.STOPPED, null, null, null, null));
        verify(mpvPlayer, never()).mediaTitle();
    }

    @Test
    void repeatedStopCallsStopThePlayerAndLeaveNoCurrentStation() {
        radioService.stop();
        radioService.stop();

        assertThat(radioService.status()).isEqualTo(new RadioStatus(RadioState.STOPPED, null, null, null, null));
        verify(mpvPlayer, org.mockito.Mockito.times(2)).stop();
        verify(mpvPlayer, never()).mediaTitle();
    }

    @Test
    void playsAUrlWithoutAStationAndCanBeStopped() {
        when(mpvPlayer.play(STREAM_URL)).thenAnswer(invocation -> {
            assertThat(radioService.status())
                    .isEqualTo(new RadioStatus(RadioState.LOADING, null, null, null, STREAM_URL));
            return RadioState.PLAYING;
        });
        when(mpvPlayer.mediaTitle()).thenReturn("Live title");
        when(mpvPlayer.metadata()).thenReturn(Map.of("artist", "Live artist"));
        RadioStatus expected = new RadioStatus(
                RadioState.PLAYING, null, "Live title", Map.of("artist", "Live artist"), STREAM_URL);

        assertThat(radioService.playUrl(STREAM_URL)).isEqualTo(expected);
        assertThat(radioService.status()).isEqualTo(expected);
        verify(mpvPlayer).play(STREAM_URL);
        verifyNoInteractions(stationRepository);

        radioService.stop();

        assertThat(radioService.status()).isEqualTo(new RadioStatus(RadioState.STOPPED, null, null, null, null));
        verify(mpvPlayer).stop();
    }

    @Test
    void clearsThePreviousStationWhenAUrlDoesNotStart() {
        playStation();
        when(mpvPlayer.play(STREAM_URL)).thenReturn(RadioState.STOPPED);

        assertThatThrownBy(() -> radioService.playUrl(STREAM_URL))
                .isInstanceOf(RadioPlaybackException.class)
                .hasMessage("De stream kon niet worden afgespeeld.");

        assertThat(radioService.status()).isEqualTo(new RadioStatus(RadioState.STOPPED, null, null, null, null));
        verify(mpvPlayer).play(STREAM_URL);
    }

    @Test
    void clearsThePreviousStationAndRethrowsWhenThePlayerFails() {
        playStation();
        MpvPlayerException failure = new MpvPlayerException("IPC failed");
        when(mpvPlayer.play(STREAM_URL)).thenThrow(failure);

        assertThatThrownBy(() -> radioService.playUrl(STREAM_URL)).isSameAs(failure);

        assertThat(radioService.status()).isEqualTo(new RadioStatus(RadioState.STOPPED, null, null, null, null));
        verify(mpvPlayer).play(STREAM_URL);
    }

    @Test
    void clearsTheDirectStreamUrlWhenSwitchingToARandomStation() {
        when(mpvPlayer.play(STREAM_URL)).thenReturn(RadioState.PLAYING);
        radioService.playUrl(STREAM_URL);
        Station station = station("Random station");
        when(stationRepository.findRandomStation()).thenAnswer(invocation -> {
            assertThat(radioService.status().streamUrl()).isNull();
            return station;
        });
        when(mpvPlayer.play(station.urlResolved())).thenReturn(RadioState.PLAYING);

        assertThat(radioService.play().streamUrl()).isEqualTo(station.urlResolved());
    }

    private void playStation() {
        Station station = station("Earlier station");
        when(stationRepository.findRandomStation()).thenReturn(station);
        when(mpvPlayer.play(station.urlResolved())).thenReturn(RadioState.PLAYING);
        radioService.play();
    }

    private static Station station(String name) {
        return new Station(null, null, null, name, null, "https://stream.test/" + name,
                "https://homepage.test", null, null, "Testland", "TL", null, null,
                "English", "en", null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
    }

    private static RadioProperties properties(Duration playTimeout) {
        return new RadioProperties(playTimeout,
                new RadioProperties.Browser("discovery.test", "test-radio/1",
                        Duration.ofSeconds(1), Duration.ofSeconds(1)),
                new RadioProperties.Mpv("mpv", Path.of("/tmp/mpv-test.sock"), "",
                        Duration.ofSeconds(1), Duration.ofSeconds(5), Duration.ofSeconds(2)));
    }
}

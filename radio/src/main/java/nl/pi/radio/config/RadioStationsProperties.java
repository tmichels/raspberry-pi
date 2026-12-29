package nl.pi.radio.config;

import nl.pi.radio.models.RadioStation;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties("radio")
public record RadioStationsProperties(List<RadioStation> stations) {
}

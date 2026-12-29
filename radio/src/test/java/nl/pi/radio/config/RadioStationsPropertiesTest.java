package nl.pi.radio.config;

import nl.pi.radio.models.RadioStation;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class RadioStationsPropertiesTest {

    @Test
    void additionalYamlReplacesTheDefaultStationList() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesConfiguration.class)
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues(
                        "spring.config.location=classpath:/application.properties",
                        "spring.config.additional-location=classpath:/custom-radio-stations.yaml")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(RadioStationsProperties.class).stations())
                            .containsExactly(new RadioStation(
                                    "Custom Radio", "https://example.test/live.mp3"));
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RadioStationsProperties.class)
    static class PropertiesConfiguration {
    }
}

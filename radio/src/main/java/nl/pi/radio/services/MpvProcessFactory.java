package nl.pi.radio.services;

import nl.pi.radio.config.RadioProperties;

import java.io.IOException;

public interface MpvProcessFactory {

    Process start(RadioProperties.Mpv properties) throws IOException;
}

package nl.pi.radio.services;

import nl.pi.radio.config.RadioProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@Component
public class DefaultMpvProcessFactory implements MpvProcessFactory {

    @Override
    public Process start(RadioProperties.Mpv properties) throws IOException {
        List<String> command = new ArrayList<>(List.of(
                properties.executable(),
                "--idle=yes",
                "--no-video",
                "--no-input-terminal",
                "--term-status-msg=",
                "--input-ipc-server=" + properties.socketPath()
        ));
        if (!properties.audioDevice().isBlank()) {
            command.add("--audio-device=" + properties.audioDevice());
        }
        return new ProcessBuilder(command).start();
    }
}

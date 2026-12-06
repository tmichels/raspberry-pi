package nl.pi.services.journal;

import java.io.IOException;
import java.util.List;

@FunctionalInterface
interface ProcessStarter {
    Process start(List<String> command) throws IOException;
}

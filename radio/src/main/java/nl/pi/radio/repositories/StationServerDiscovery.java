package nl.pi.radio.repositories;

import java.time.Duration;
import java.util.List;

public interface StationServerDiscovery {

    /** Geeft de ontdekte servers terug in de volgorde waarin ze geprobeerd worden. */
    List<String> discover(Duration timeout);
}

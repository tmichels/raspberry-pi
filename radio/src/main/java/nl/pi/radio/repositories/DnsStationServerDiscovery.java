package nl.pi.radio.repositories;

import nl.pi.radio.config.RadioProperties;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class DnsStationServerDiscovery implements StationServerDiscovery {

    private static final ExecutorService DNS_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private final String discoveryHost;
    private final DnsLookup dnsLookup;

    public DnsStationServerDiscovery(RadioProperties properties, DnsLookup dnsLookup) {
        this.discoveryHost = properties.browser().discoveryHost();
        this.dnsLookup = dnsLookup;
    }

    @Override
    public List<String> discover(Duration timeout) {
        Future<List<String>> lookup = DNS_EXECUTOR.submit(this::lookupHostnames);
        try {
            return lookup.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException exception) {
            lookup.cancel(true);
            throw new StationRepositoryException("Radio Browser DNS discovery timed out", exception);
        } catch (InterruptedException exception) {
            lookup.cancel(true);
            Thread.currentThread().interrupt();
            throw new StationRepositoryException("Radio Browser DNS discovery was interrupted", exception);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof StationRepositoryException repositoryException) {
                throw repositoryException;
            }
            throw new StationRepositoryException("Radio Browser DNS discovery failed", cause);
        }
    }

    private List<String> lookupHostnames() {
        InetAddress[] addresses;
        try {
            addresses = dnsLookup.lookup(discoveryHost);
        } catch (Exception exception) {
            throw new StationRepositoryException("Could not resolve Radio Browser discovery host", exception);
        }

        LinkedHashSet<String> hostnames = new LinkedHashSet<>();
        for (InetAddress address : addresses) {
            String hostname;
            try {
                hostname = dnsLookup.reverseHostname(address);
            } catch (Exception ignored) {
                continue;
            }
            if (hostname == null || hostname.isBlank()
                    || hostname.equalsIgnoreCase(address.getHostAddress())) {
                continue;
            }
            String normalized = hostname.strip().replaceFirst("\\.$", "").toLowerCase(Locale.ROOT);
            hostnames.add(normalized);
        }
        List<String> servers = new ArrayList<>(hostnames);
        Collections.shuffle(servers);
        return servers;
    }
}

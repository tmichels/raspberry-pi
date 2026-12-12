package nl.pi.radio.repositories;

import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;

@Component
public class SystemDnsLookup implements DnsLookup {

    @Override
    public InetAddress[] lookup(String hostname) throws UnknownHostException {
        return InetAddress.getAllByName(hostname);
    }

    @Override
    public String reverseHostname(InetAddress address) {
        return address.getCanonicalHostName();
    }
}

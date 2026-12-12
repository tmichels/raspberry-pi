package nl.pi.radio.repositories;

import java.net.InetAddress;
import java.net.UnknownHostException;

public interface DnsLookup {

    InetAddress[] lookup(String hostname) throws UnknownHostException;

    String reverseHostname(InetAddress address) throws UnknownHostException;
}

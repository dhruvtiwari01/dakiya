package dev.dakiya.endpoint;

import java.net.*;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class EndpointUrlValidator {
    private final boolean allowHttp;
    private final boolean allowLocalEndpoints;
    private static final List<String> BLOCKED = List.of("0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.0.0.0/24", "192.0.2.0/24", "192.168.0.0/16", "198.18.0.0/15", "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/4", "240.0.0.0/4", "::/128", "::1/128", "fc00::/7", "fe80::/10", "ff00::/8", "2001:db8::/32");
    public EndpointUrlValidator(
            @Value("${dakiya.allow-http-endpoints:false}") boolean allowHttp,
            @Value("${dakiya.allow-local-endpoints:false}") boolean allowLocalEndpoints) {
        this.allowHttp = allowHttp;
        this.allowLocalEndpoints = allowLocalEndpoints;
    }

    public URI validate(String value) {
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            if ((!scheme.equals("https") && !(allowHttp && scheme.equals("http"))) || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null) throw new IllegalArgumentException("Endpoint must be a valid HTTPS URL without credentials or fragment");
            String host = uri.getHost();
            if (isMetadataHost(host) || isLocalHost(host) && !allowLocalEndpoints) throw new IllegalArgumentException("Endpoint host is not publicly routable");
            resolveAndValidate(host);
            return uri;
        } catch (URISyntaxException | UnknownHostException e) {
            throw new IllegalArgumentException("Endpoint URL is invalid or cannot be resolved", e);
        }
    }

    public List<InetAddress> resolveAndValidate(String host) throws UnknownHostException {
        if (isMetadataHost(host) || isLocalHost(host) && !allowLocalEndpoints) throw new UnknownHostException("Endpoint host is not publicly routable");
        InetAddress[] addresses = InetAddress.getAllByName(host);
        for (InetAddress address : addresses) {
            boolean allowedLoopback = allowLocalEndpoints && address.isLoopbackAddress();
            for (String cidr : BLOCKED) {
                if (contains(cidr, address) && !allowedLoopback) throw new UnknownHostException("Endpoint resolves to a non-public address");
            }
            if (allowedLoopback) continue;
            if (!address.isAnyLocalAddress() && !address.isLoopbackAddress() && !address.isLinkLocalAddress() && !address.isSiteLocalAddress() && !address.isMulticastAddress()) continue;
            throw new UnknownHostException("Endpoint resolves to a non-public address");
        }
        return List.of(addresses);
    }

    private boolean isLocalHost(String host) {
        return host.equalsIgnoreCase("localhost") || host.endsWith(".localhost");
    }

    private boolean isMetadataHost(String host) {
        return host.equalsIgnoreCase("metadata.google.internal") || host.equalsIgnoreCase("metadata");
    }
    private boolean contains(String cidr, InetAddress address) {
        try {
            String[] parts = cidr.split("/"); byte[] network = InetAddress.getByName(parts[0]).getAddress(); byte[] candidate = address.getAddress();
            if (network.length != candidate.length) return false;
            int bits = Integer.parseInt(parts[1]);
            for (int i=0; i<network.length && bits>0; i++) { int take=Math.min(8,bits), mask=(0xff << (8-take)) & 0xff; if ((network[i]&mask)!=(candidate[i]&mask)) return false; bits-=take; }
            return true;
        } catch (Exception e) { throw new IllegalStateException("Invalid built-in network range", e); }
    }
}

package dev.dakiya.endpoint;

import java.net.*;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class EndpointUrlValidator {
    private final boolean allowHttp;
    private final boolean allowLocalEndpoints;
    private final boolean productionSafety;
    private final URI inboxBaseUri;
    private static final Pattern INBOX_PATH = Pattern.compile("/inbox/[A-Za-z0-9_-]{20,80}/?");
    private static final List<String> BLOCKED = List.of("0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.0.0.0/24", "192.0.2.0/24", "192.168.0.0/16", "198.18.0.0/15", "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/4", "240.0.0.0/4", "::/128", "::1/128", "fc00::/7", "fe80::/10", "ff00::/8", "2001:db8::/32");
    @Autowired
    public EndpointUrlValidator(
            @Value("${dakiya.allow-http-endpoints:false}") boolean allowHttp,
            @Value("${dakiya.allow-local-endpoints:false}") boolean allowLocalEndpoints,
            @Value("${dakiya.production-safety:false}") boolean productionSafety,
            @Value("${dakiya.inbox.base-url:http://localhost:8080}") String inboxBaseUrl) {
        this.allowHttp = allowHttp;
        this.allowLocalEndpoints = allowLocalEndpoints;
        this.productionSafety = productionSafety;
        try { this.inboxBaseUri = new URI(inboxBaseUrl); }
        catch (URISyntaxException invalid) { throw new IllegalStateException("DAKIYA_INBOX_BASE_URL must be a valid URL", invalid); }
        if (productionSafety && allowHttp) throw new IllegalStateException("Production safety cannot allow HTTP endpoints");
    }

    public EndpointUrlValidator(boolean allowHttp, boolean allowLocalEndpoints) {
        this(allowHttp, allowLocalEndpoints, false, "http://localhost:8080");
    }

    public URI validate(String value) {
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null || uri.getQuery() != null) throw new IllegalArgumentException("Endpoint must be a valid URL without credentials, query, or fragment");
            String host = uri.getHost();
            if (productionSafety && (!scheme.equals("https") || uri.getPort() != -1 && uri.getPort() != 443)) throw new IllegalArgumentException("Production endpoints must use HTTPS on the default port");
            if (isInboxUri(uri)) return uri;
            if (!scheme.equals("https") && !(allowHttp && scheme.equals("http"))) throw new IllegalArgumentException("Endpoint must use HTTPS unless local HTTP endpoints are enabled");
            if (isMetadataHost(host) || isLocalHost(host) && !allowLocalEndpoints) throw new IllegalArgumentException("Endpoint host is not publicly routable");
            resolveAndValidate(host);
            return uri;
        } catch (URISyntaxException | UnknownHostException e) {
            throw new IllegalArgumentException("Endpoint URL is invalid or cannot be resolved", e);
        }
    }

    public List<InetAddress> resolveAndValidate(String host) throws UnknownHostException {
        return resolveAndValidate(host, false);
    }

    public List<InetAddress> resolveAndValidate(String host, boolean explicitInboxAllow) throws UnknownHostException {
        if (explicitInboxAllow && matchesInboxHost(host)) return List.of(InetAddress.getAllByName(host));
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

    public boolean isInboxUri(URI uri) {
        if (uri == null || uri.getUserInfo() != null || uri.getFragment() != null || uri.getQuery() != null) return false;
        return sameOrigin(uri, inboxBaseUri) && INBOX_PATH.matcher(uri.getPath() == null ? "" : uri.getPath()).matches();
    }

    private boolean matchesInboxHost(String host) {
        return host != null && inboxBaseUri.getHost() != null && host.equalsIgnoreCase(inboxBaseUri.getHost());
    }

    private boolean sameOrigin(URI candidate, URI base) {
        return candidate.getScheme() != null && base.getScheme() != null
                && candidate.getScheme().toLowerCase(Locale.ROOT).equals(base.getScheme().toLowerCase(Locale.ROOT))
                && candidate.getHost() != null && base.getHost() != null
                && candidate.getHost().equalsIgnoreCase(base.getHost())
                && effectivePort(candidate) == effectivePort(base);
    }

    private int effectivePort(URI uri) {
        if (uri.getPort() != -1) return uri.getPort();
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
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

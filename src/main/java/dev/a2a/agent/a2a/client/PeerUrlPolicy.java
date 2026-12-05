package dev.a2a.agent.a2a.client;

import dev.a2a.agent.a2a.client.PeerCallException.Code;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.stereotype.Component;

/**
 * Validates and normalizes peer A2A URLs, enforcing HTTPS/private-origin allowlist,
 * same-origin card endpoints, and SSRF IP filtering.
 */
@Component
public class PeerUrlPolicy {

    private static final int MAX_URL_LENGTH = 500;

    private final Set<String> allowedPrivateOrigins;
    private final DnsResolver dnsResolver;

    @FunctionalInterface
    public interface DnsResolver {
        InetAddress[] resolveAll(String host) throws UnknownHostException;
    }

    @Autowired
    public PeerUrlPolicy(OutboundA2aProperties props) {
        this(props, InetAddress::getAllByName);
    }

    public PeerUrlPolicy(OutboundA2aProperties props, DnsResolver dnsResolver) {
        this.dnsResolver = dnsResolver;
        Set<String> normalized = new LinkedHashSet<>();
        if (props != null && props.allowedPrivateOrigins() != null) {
            for (String raw : props.allowedPrivateOrigins()) {
                if (raw != null && !raw.isBlank()) {
                    String origin = parseOriginStrict(raw.trim());
                    normalized.add(origin);
                }
            }
        }
        this.allowedPrivateOrigins = Set.copyOf(normalized);
    }

    /**
     * Validates and normalizes a peer base URL, resolving DNS to block SSRF targets.
     */
    public String normalizeAndValidateBaseUrl(String rawUrl) {
        URI uri = parseValidatedUri(rawUrl);
        String origin = toNormalizedOrigin(uri);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        boolean privateAllowed = allowedPrivateOrigins.contains(origin);

        if ("http".equals(scheme) && !privateAllowed) {
            throw new PeerCallException(
                    Code.URL_BLOCKED,
                    "HTTPS is required unless the peer origin is explicitly allowed in A2A_ALLOWED_PRIVATE_ORIGINS."
            );
        }

        validatePath(uri.getRawPath());
        validateResolvedAddresses(uri.getHost(), privateAllowed);

        String path = uri.getRawPath();
        if (path == null || path.equals("/")) {
            return origin;
        }
        String trimmedPath = path.replaceAll("/+$", "");
        return origin + trimmedPath;
    }

    /**
     * Checks whether an already-normalized baseUrl belongs to the configured private-origin allowlist.
     */
    public boolean isAllowedPrivateOrigin(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(baseUrl);
            return allowedPrivateOrigins.contains(toNormalizedOrigin(uri));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    /**
     * Ensures an RPC endpoint advertised in a peer's Agent Card stays on the exact same origin as baseUrl.
     */
    public String validateSameOriginEndpoint(String normalizedBaseUrl, String candidateUrl) {
        URI base = parseValidatedUri(normalizedBaseUrl);
        URI candidate = parseValidatedUri(candidateUrl);
        if (!toNormalizedOrigin(base).equals(toNormalizedOrigin(candidate))) {
            throw new PeerCallException(
                    Code.URL_BLOCKED,
                    "Peer Agent Card endpoint must share the same origin as the registered peer baseUrl."
            );
        }
        validatePath(candidate.getRawPath());
        String path = candidate.getRawPath();
        if (path == null || path.isEmpty()) {
            return toNormalizedOrigin(candidate);
        }
        return toNormalizedOrigin(candidate) + path;
    }

    /**
     * Appends a well-known relative path onto a normalized base URL without dropping base path prefixes.
     */
    public String joinPath(String normalizedBaseUrl, String relativePath) {
        String base = normalizedBaseUrl.replaceAll("/+$", "");
        String rel = relativePath.startsWith("/") ? relativePath : "/" + relativePath;
        return base + rel;
    }

    public InetAddressFilter createAddressFilter(boolean allowPrivateForOrigin) {
        InetAddressFilter external = InetAddressFilter.externalAddresses();
        InetAddressFilter publicOnly = addr -> external.matches(addr) && !isBlockedSpecialAddress(addr);
        if (!allowPrivateForOrigin) {
            return publicOnly;
        }
        return addr -> !isAlwaysBlockedAddress(addr)
                && (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || publicOnly.matches(addr));
    }

    private void validateResolvedAddresses(String host, boolean privateAllowed) {
        InetAddress[] addresses;
        try {
            addresses = dnsResolver.resolveAll(host);
        } catch (UnknownHostException ex) {
            throw new PeerCallException(Code.PEER_ERROR, "Peer hostname could not be resolved.", ex);
        }
        if (addresses == null || addresses.length == 0) {
            throw new PeerCallException(Code.PEER_ERROR, "Peer hostname resolved to no addresses.");
        }
        InetAddressFilter filter = createAddressFilter(privateAllowed);
        for (InetAddress address : addresses) {
            if (!filter.matches(address)) {
                throw new PeerCallException(
                        Code.URL_BLOCKED,
                        "Peer URL resolves to a blocked internal or special-purpose network address."
                );
            }
        }
    }

    private static boolean isAlwaysBlockedAddress(InetAddress addr) {
        return addr.isLinkLocalAddress()
                || addr.isMulticastAddress()
                || addr.isAnyLocalAddress()
                || isZeroOrCgnatIpv4(addr);
    }

    private static boolean isBlockedSpecialAddress(InetAddress addr) {
        return isAlwaysBlockedAddress(addr)
                || InetAddressFilter.specialPurpose().matches(addr)
                || InetAddressFilter.multicast().matches(addr);
    }

    private static boolean isZeroOrCgnatIpv4(InetAddress addr) {
        byte[] raw = addr.getAddress();
        if (raw.length != 4 && addr instanceof Inet4Address) {
            return false;
        }
        if (raw.length == 4) {
            int first = raw[0] & 0xFF;
            int second = raw[1] & 0xFF;
            // 0.0.0.0/8 ("this network") or 100.64.0.0/10 (CGNAT)
            return first == 0 || (first == 100 && second >= 64 && second <= 127);
        }
        return false;
    }

    private static URI parseValidatedUri(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new PeerCallException(Code.URL_BLOCKED, "Peer URL is required.");
        }
        String trimmed = rawUrl.trim();
        if (trimmed.length() > MAX_URL_LENGTH || trimmed.chars().anyMatch(Character::isWhitespace)) {
            throw new PeerCallException(Code.URL_BLOCKED, "Peer URL is invalid or exceeds maximum length.");
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException ex) {
            throw new PeerCallException(Code.URL_BLOCKED, "Peer URL syntax is invalid.", ex);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new PeerCallException(Code.URL_BLOCKED, "Only http and https peer URLs are supported.");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new PeerCallException(Code.URL_BLOCKED, "Peer URL must not contain userinfo, query, or fragment.");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new PeerCallException(Code.URL_BLOCKED, "Peer URL must include a valid hostname.");
        }
        if (uri.getPort() > 65535 || uri.getPort() == 0) {
            throw new PeerCallException(Code.URL_BLOCKED, "Peer URL port is invalid.");
        }
        return uri;
    }

    private static String parseOriginStrict(String rawOrigin) {
        URI uri = parseValidatedUri(rawOrigin);
        String path = uri.getRawPath();
        if (path != null && !path.isEmpty() && !"/".equals(path)) {
            throw new PeerCallException(Code.URL_BLOCKED, "Allowed private origin must not include a path: " + rawOrigin);
        }
        return toNormalizedOrigin(uri);
    }

    private static void validatePath(String rawPath) {
        if (rawPath != null && (rawPath.contains("/../") || rawPath.endsWith("/..") || rawPath.contains("\\"))) {
            throw new PeerCallException(Code.URL_BLOCKED, "Peer URL path contains invalid traversal segments.");
        }
    }

    private static String toNormalizedOrigin(URI uri) {
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.contains(":") && !host.startsWith("[")) {
            host = "[" + host + "]";
        }
        int port = uri.getPort();
        int defaultPort = "https".equals(scheme) ? 443 : 80;
        String portSuffix = (port == -1 || port == defaultPort) ? "" : ":" + port;
        return scheme + "://" + host + portSuffix;
    }
}

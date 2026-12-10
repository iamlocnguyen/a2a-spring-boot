package dev.a2a.service;

import dev.a2a.config.A2aOutboundProperties;
import dev.a2a.exception.PeerCallException;
import dev.a2a.exception.PeerCallException.Code;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * URL normalization and SSRF defense policy for outbound A2A peer connections.
 *
 * <p>Validates both syntax (scheme, host, port, no userinfo/fragment/null bytes) and resolved IP
 * addresses (blocking loopback, link-local/cloud metadata {@code 169.254.169.254}, RFC 1918 private,
 * CGNAT {@code 100.64.0.0/10}, IPv6 ULA {@code fc00::/7}, and multicast) unless
 * {@code a2a.outbound.allow-loopback=true}.
 */
@Component
public class PeerUrlPolicy {

    private final boolean allowLoopback;

    public PeerUrlPolicy(A2aOutboundProperties props) {
        this.allowLoopback = props.allowLoopback();
    }

    /**
     * Validates and normalizes a peer base URL (lowercase scheme/host, no trailing slash, no query/fragment/userinfo).
     *
     * @param rawUrl User-supplied base URL.
     * @return Normalized base URL string.
     * @throws PeerCallException with {@link Code#INVALID_URL} or {@link Code#BLOCKED_HOST} if rejected.
     */
    public String normalizeAndValidateBaseUrl(String rawUrl) {
        URI uri = parseAndValidateUri(rawUrl, false);
        validateResolvedAddresses(uri.getHost());
        String normalizedPath = stripTrailingSlash(uri.getRawPath());
        return formatOrigin(uri) + normalizedPath;
    }

    /**
     * Validates a JSON-RPC endpoint URL extracted from an untrusted Agent Card.
     *
     * <p>Enforces the same host as the registered {@code baseUrl} to prevent Agent Card poisoning
     * (redirecting outbound calls or Bearer tokens to a third-party host).
     *
     * @param registeredBaseUrl Previously normalized base URL of the peer.
     * @param candidateRpcUrl   Endpoint URL declared inside the peer's Agent Card (may be relative or absolute).
     * @return Validated absolute RPC URL string.
     * @throws PeerCallException if invalid, cross-host, or resolves to a blocked IP.
     */
    public String validateCardRpcUrl(String registeredBaseUrl, String candidateRpcUrl) {
        if (candidateRpcUrl == null || candidateRpcUrl.isBlank()) {
            return registeredBaseUrl;
        }
        URI baseUri = parseAndValidateUri(registeredBaseUrl, false);
        String trimmed = candidateRpcUrl.strip();
        URI resolved;
        try {
            URI parsed = new URI(trimmed);
            resolved = parsed.isAbsolute() ? parsed : baseUri.resolve(parsed);
        } catch (URISyntaxException | IllegalArgumentException ex) {
            throw new PeerCallException(Code.INVALID_URL, "Peer Agent Card contains an invalid endpoint URL.");
        }

        URI validated = parseAndValidateUri(resolved.toString(), true);
        if (!baseUri.getHost().equalsIgnoreCase(validated.getHost())) {
            throw new PeerCallException(
                    Code.BLOCKED_HOST, "Peer Agent Card endpoint host must match the registered peer host.");
        }
        validateResolvedAddresses(validated.getHost());
        return validated.toString();
    }

    /**
     * Runtime {@code InetAddressFilter} predicate invoked by Spring Boot's HTTP client at connection
     * time to defeat DNS rebinding attacks.
     *
     * @param address Resolved IP address about to be connected to.
     * @return {@code true} if connecting to this IP is permitted; {@code false} to block.
     */
    public boolean isAllowedAddress(InetAddress address) {
        if (address == null) {
            return false;
        }
        if (allowLoopback) {
            return !address.isMulticastAddress() && !address.isAnyLocalAddress();
        }
        return !isForbiddenAddress(address);
    }

    /**
     * Extracts a readable default peer name from a normalized base URL (its host).
     */
    public String extractHostName(String normalizedBaseUrl) {
        return URI.create(normalizedBaseUrl).getHost();
    }

    /**
     * Checks whether an IP address belongs to a private, loopback, link-local, metadata, CGNAT, ULA, or multicast range.
     */
    static boolean isForbiddenAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            // 0.0.0.0/8 ("this network")
            if (b0 == 0) {
                return true;
            }
            // CGNAT 100.64.0.0/10
            if (b0 == 100 && (b1 & 0xC0) == 64) {
                return true;
            }
            // Link-local & cloud metadata 169.254.0.0/16 (defensive explicit check)
            if (b0 == 169 && b1 == 254) {
                return true;
            }
            return false;
        }
        if (bytes.length == 16) {
            // IPv6 Unique Local Address fc00::/7
            int b0 = bytes[0] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) {
                return true;
            }
        }
        return false;
    }

    private URI parseAndValidateUri(String rawUrl, boolean allowQuery) {
        if (rawUrl == null || rawUrl.isBlank() || rawUrl.indexOf('\u0000') >= 0) {
            throw new PeerCallException(Code.INVALID_URL, "Peer URL must not be blank or contain control characters.");
        }
        URI uri;
        try {
            uri = new URI(rawUrl.strip());
        } catch (URISyntaxException ex) {
            throw new PeerCallException(Code.INVALID_URL, "Peer URL is not a valid URI.");
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !("http".equals(scheme) && allowLoopback)) {
            throw new PeerCallException(
                    Code.INVALID_URL,
                    allowLoopback
                            ? "Peer URL must use http or https."
                            : "Peer URL must use https when allow-loopback is disabled.");
        }
        if (uri.getRawUserInfo() != null) {
            throw new PeerCallException(Code.INVALID_URL, "Peer URL must not contain credentials (userinfo).");
        }
        if (uri.getFragment() != null) {
            throw new PeerCallException(Code.INVALID_URL, "Peer URL must not contain a fragment.");
        }
        if (!allowQuery && uri.getRawQuery() != null) {
            throw new PeerCallException(Code.INVALID_URL, "Peer baseUrl must not contain query parameters.");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new PeerCallException(Code.INVALID_URL, "Peer URL must contain a valid host.");
        }
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535)) {
            throw new PeerCallException(Code.INVALID_URL, "Peer URL port is out of valid range.");
        }
        return uri;
    }

    private void validateResolvedAddresses(String host) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException ex) {
            // Allow registration to fail cleanly with UNREACHABLE/BLOCKED_HOST if DNS cannot resolve.
            throw new PeerCallException(Code.BLOCKED_HOST, "Peer host could not be resolved.", ex);
        }
        if (addresses.length == 0) {
            throw new PeerCallException(Code.BLOCKED_HOST, "Peer host resolved to no addresses.");
        }
        for (InetAddress addr : addresses) {
            if (!isAllowedAddress(addr)) {
                throw new PeerCallException(Code.BLOCKED_HOST, "Peer host resolves to a restricted network address.");
            }
        }
    }

    private static String formatOrigin(URI uri) {
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean isDefaultPort = (port == -1)
                || ("http".equals(scheme) && port == 80)
                || ("https".equals(scheme) && port == 443);
        return isDefaultPort ? scheme + "://" + host : scheme + "://" + host + ":" + port;
    }

    private static String stripTrailingSlash(String path) {
        if (path == null || path.isEmpty() || "/".equals(path)) {
            return "";
        }
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') {
            end--;
        }
        return path.substring(0, end);
    }
}

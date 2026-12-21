package dev.hookrelay.subscription;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Decides whether a URL may be registered as a webhook endpoint.
 *
 * The URL must be absolute, at most 2000 characters and use {@code https}. When private URLs are not
 * allowed, the host must also resolve only to public addresses; when they are allowed, plain {@code http}
 * and private hosts are accepted.
 */
@Component
class UrlPolicy {

    private final boolean allowPrivate;

    /**
     * Creates a policy.
     *
     * @param allowPrivate whether {@code http} and loopback, site-local, link-local or wildcard hosts are allowed
     */
    UrlPolicy(@Value("${webhook.allow-private-urls:false}") boolean allowPrivate) {
        this.allowPrivate = allowPrivate;
    }

    /**
     * Checks a URL against the policy.
     *
     * @param url the candidate webhook URL
     * @throws InvalidUrlException if the URL is blank, too long, malformed, not absolute, has a disallowed scheme or, when private URLs are not allowed, resolves to a private address or not at all
     */
    // shortcut: checked at creation only, re-check at send time if untrusted customers can register URLs
    void validate(String url) {
        if (url == null || url.isBlank() || url.length() > 2000) {
            throw new InvalidUrlException("url must be 1 to 2000 characters");
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new InvalidUrlException("url is malformed");
        }
        String host = uri.getHost();
        if (!uri.isAbsolute() || host == null || host.isBlank()) {
            throw new InvalidUrlException("url must be absolute with a host");
        }
        String scheme = uri.getScheme();
        boolean schemeAllowed = "https".equalsIgnoreCase(scheme) || (allowPrivate && "http".equalsIgnoreCase(scheme));
        if (!schemeAllowed) {
            throw new InvalidUrlException(allowPrivate ? "url must be http or https" : "url must be https");
        }
        if (allowPrivate) {
            return;
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address.isLoopbackAddress() || address.isSiteLocalAddress()
                        || address.isLinkLocalAddress() || address.isAnyLocalAddress()) {
                    throw new InvalidUrlException("url must not point to a private address");
                }
            }
        } catch (UnknownHostException e) {
            throw new InvalidUrlException("url host cannot be resolved");
        }
    }
}

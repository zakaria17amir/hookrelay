package dev.hookrelay.subscription;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class UrlPolicy {

    private final boolean allowPrivate;

    UrlPolicy(@Value("${webhook.allow-private-urls:false}") boolean allowPrivate) {
        this.allowPrivate = allowPrivate;
    }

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

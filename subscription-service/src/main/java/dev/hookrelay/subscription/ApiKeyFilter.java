package dev.hookrelay.subscription;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Rejects requests that lack a valid {@code X-Api-Key} header with {@code 401}.
 *
 * The header is compared with the configured {@code webhook.api-key} in constant time.
 * A blank configured key rejects every request. {@code /actuator/health} is exempt.
 */
@Component
class ApiKeyFilter extends OncePerRequestFilter {

    private final byte[] apiKey;

    /**
     * Creates the filter.
     *
     * @param apiKey the expected key; blank means no request is accepted
     */
    ApiKeyFilter(@Value("${webhook.api-key:}") String apiKey) {
        this.apiKey = apiKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().equals("/actuator/health");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String provided = request.getHeader("X-Api-Key");
        if (apiKey.length == 0 || provided == null
                || !MessageDigest.isEqual(apiKey, provided.getBytes(StandardCharsets.UTF_8))) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        chain.doFilter(request, response);
    }
}

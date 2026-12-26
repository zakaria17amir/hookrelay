package dev.hookrelay.delivery.sending;

/**
 * Outcome of one send.
 *
 * @param responseStatus the HTTP status, or {@code null} if no response arrived
 * @param error a description of the failure, or {@code null} if a response arrived
 * @param durationMs how long the attempt took in milliseconds
 */
public record AttemptResult(Integer responseStatus, String error, long durationMs) {

    /**
     * Tells whether the receiver accepted the request.
     *
     * @return {@code true} for any 2xx status
     */
    public boolean success() {
        return responseStatus != null && responseStatus >= 200 && responseStatus <= 299;
    }
}

package aisafe.shared.domain;

/**
 * A service this operation depends on cannot answer (circuit open, timeout, all retries failed) and there
 * is no safe default. The command is refused with 503 instead of guessing.
 */
public class DependencyUnavailableException extends DomainException {
    public DependencyUnavailableException(String message) {
        super(message);
    }
}

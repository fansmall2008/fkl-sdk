package com.fkl.sdk.auth;

import java.util.Optional;

/**
 * Storage strategy for the device bearer token.
 * <p>
 * The token is shown by FK only once (on registration or manual device creation). Agents should persist it
 * in a location that is not world-readable, never commit it to source control and never log it.
 */
public interface TokenStore {

    /** Loads the stored token, if any. */
    Optional<String> load();

    /** Persists the token, replacing any previously stored value. */
    void save(String token);

    /** Removes the stored token. */
    void clear();
}

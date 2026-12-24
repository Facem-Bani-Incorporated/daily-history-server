package com.facem_bani_inc.daily_history_server.stats;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the owners' private statistics page. The password and the key come from the
 * environment and are empty by default, which leaves the page switched off.
 *
 * @param password     what the two owners type to open the page
 * @param posthogKey   a PostHog key that may only run saved endpoints (scope {@code endpoint:read})
 * @param posthogUrl   the PostHog project that holds the {@code stats_*} endpoints
 * @param captureUrl   where order events are sent
 * @param projectToken the project's public, write-only token, the same one the site ships
 */
@ConfigurationProperties(prefix = "stats")
public record StatsProperties(
        String password,
        String posthogKey,
        String posthogUrl,
        String captureUrl,
        String projectToken
) {
    /** A shorter password leaves the page off: anyone who knows the address can try to guess it. */
    static final int MIN_PASSWORD_LENGTH = 10;

    boolean pageEnabled() {
        return password != null && password.length() >= MIN_PASSWORD_LENGTH
                && posthogKey != null && !posthogKey.isBlank();
    }

    boolean captureEnabled() {
        return captureUrl != null && !captureUrl.isBlank()
                && projectToken != null && !projectToken.isBlank();
    }
}

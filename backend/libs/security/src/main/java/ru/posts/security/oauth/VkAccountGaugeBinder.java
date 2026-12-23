package ru.posts.security.oauth;

import ru.posts.persistence.jdbc.VkAccountIncidentJdbc;

/** Registers scrape-time gauges. Labels stay empty: no user or account ids. */
public class VkAccountGaugeBinder {

    public VkAccountGaugeBinder(VkTokenMetrics metrics, VkAccountIncidentJdbc incidents) {
        if (metrics != null && incidents != null) {
            metrics.bindGauges(incidents::countAccountsMissingScopes, incidents::countPublicationsWaitingPermissions);
        }
    }
}

package com.chatsystem.server.retention;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "chatsystem.retention", name = "enabled", havingValue = "true")
public class RetentionJob {
    private static final Logger LOG = LoggerFactory.getLogger(RetentionJob.class);
    private final RetentionService service;

    public RetentionJob(RetentionService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${chatsystem.retention.fixed-delay-ms:3600000}",
            initialDelayString = "${chatsystem.retention.initial-delay-ms:60000}")
    public void sweep() {
        var records = service.cleanupExpiredRecords();
        var accounts = service.purgeDeletedAccounts();
        LOG.info("Retention sweep: backups={}, emailCodes={}, registrations={}, passwordTokens={}, accountsPurged={}, accountsDeferred={}",
                records.replacedBackups(), records.emailCodes(), records.registrations(), records.passwordTokens(),
                accounts.purgedAccounts(), accounts.deferredAccounts());
        if (accounts.deferredAccounts() > 0) {
            LOG.warn("Retention deferred {} account purges due to FK references; no linked history was discarded",
                    accounts.deferredAccounts());
        }
    }
}

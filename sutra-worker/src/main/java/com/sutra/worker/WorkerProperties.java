package com.sutra.worker;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Runtime configuration properties controlling worker polling, concurrency, and lease heartbeats.
 */
@ConfigurationProperties(prefix = "sutra.worker")
public class WorkerProperties {

    private boolean enabled = true;
    private String workerName = "sutra-worker-1";
    private int maxConcurrency = 4;
    private Duration pollInterval = Duration.ofMillis(250);
    private Duration leaseDuration = Duration.ofSeconds(30);
    private Duration leaseHeartbeatInterval = Duration.ofSeconds(5);
    private Duration workerHeartbeatInterval = Duration.ofSeconds(10);
    private Duration webhookTimeout = Duration.ofSeconds(5);
    private boolean allowPrivateNetworkWebhooks = false;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getWorkerName() {
        return workerName;
    }

    public void setWorkerName(String workerName) {
        this.workerName = workerName;
    }

    public int getMaxConcurrency() {
        return maxConcurrency;
    }

    public void setMaxConcurrency(int maxConcurrency) {
        this.maxConcurrency = maxConcurrency;
    }

    public Duration getPollInterval() {
        return pollInterval;
    }

    public void setPollInterval(Duration pollInterval) {
        this.pollInterval = pollInterval;
    }

    public Duration getLeaseDuration() {
        return leaseDuration;
    }

    public void setLeaseDuration(Duration leaseDuration) {
        this.leaseDuration = leaseDuration;
    }

    public Duration getLeaseHeartbeatInterval() {
        return leaseHeartbeatInterval;
    }

    public void setLeaseHeartbeatInterval(Duration leaseHeartbeatInterval) {
        this.leaseHeartbeatInterval = leaseHeartbeatInterval;
    }

    public Duration getWorkerHeartbeatInterval() {
        return workerHeartbeatInterval;
    }

    public void setWorkerHeartbeatInterval(Duration workerHeartbeatInterval) {
        this.workerHeartbeatInterval = workerHeartbeatInterval;
    }

    public Duration getWebhookTimeout() {
        return webhookTimeout;
    }

    public void setWebhookTimeout(Duration webhookTimeout) {
        this.webhookTimeout = webhookTimeout;
    }

    public boolean isAllowPrivateNetworkWebhooks() {
        return allowPrivateNetworkWebhooks;
    }

    public void setAllowPrivateNetworkWebhooks(boolean allowPrivateNetworkWebhooks) {
        this.allowPrivateNetworkWebhooks = allowPrivateNetworkWebhooks;
    }
}

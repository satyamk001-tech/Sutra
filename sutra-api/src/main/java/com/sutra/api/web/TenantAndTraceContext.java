package com.sutra.api.web;

/**
 * Thread-scoped holder for request tenant isolation and W3C distributed trace context.
 */
public final class TenantAndTraceContext {

    public static final String DEFAULT_TENANT = "default";

    private static final ThreadLocal<String> TENANT_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> TRACEPARENT = new ThreadLocal<>();

    private TenantAndTraceContext() {
    }

    public static void set(String tenantId, String traceparent) {
        TENANT_ID.set((tenantId == null || tenantId.isBlank()) ? DEFAULT_TENANT : tenantId);
        TRACEPARENT.set(traceparent);
    }

    public static void overrideTenantId(String tenantId) {
        if (tenantId != null && !tenantId.isBlank()) {
            TENANT_ID.set(tenantId.trim());
        }
    }

    public static String currentTenantId() {
        String tenant = TENANT_ID.get();
        return (tenant == null || tenant.isBlank()) ? DEFAULT_TENANT : tenant;
    }

    public static String currentTraceparent() {
        return TRACEPARENT.get();
    }

    public static void clear() {
        TENANT_ID.remove();
        TRACEPARENT.remove();
    }
}

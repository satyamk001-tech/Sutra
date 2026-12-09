package com.sutra.api.web;

/**
 * Thread-scoped holder for verified request tenant isolation, effective RBAC role,
 * and W3C distributed trace context.
 */
public final class TenantAndTraceContext {

    public static final String DEFAULT_TENANT = "default";

    private static final ThreadLocal<String> TENANT_ID = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> TENANT_LOCKED = new ThreadLocal<>();
    private static final ThreadLocal<String> ROLE = new ThreadLocal<>();
    private static final ThreadLocal<String> TRACEPARENT = new ThreadLocal<>();

    private TenantAndTraceContext() {
    }

    public static void set(String tenantId, String traceparent) {
        TENANT_ID.set((tenantId == null || tenantId.isBlank()) ? DEFAULT_TENANT : tenantId);
        TENANT_LOCKED.set(Boolean.FALSE);
        ROLE.set("ADMIN");
        TRACEPARENT.set(traceparent);
    }

    /**
     * Locks tenant context from a cryptographically verified credential (e.g., JWT {@code tenant_id} claim)
     * so caller-supplied headers cannot spoof tenant boundaries.
     */
    public static void lockAuthenticatedTenant(String tenantId) {
        if (tenantId != null && !tenantId.isBlank()) {
            TENANT_ID.set(tenantId.trim());
            TENANT_LOCKED.set(Boolean.TRUE);
        }
    }

    public static void setAuthenticatedRole(String role) {
        if (role != null && !role.isBlank()) {
            ROLE.set(role.trim());
        }
    }

    public static String currentTenantId() {
        String tenant = TENANT_ID.get();
        return (tenant == null || tenant.isBlank()) ? DEFAULT_TENANT : tenant;
    }

    public static boolean isTenantLocked() {
        return Boolean.TRUE.equals(TENANT_LOCKED.get());
    }

    public static String currentRole() {
        String role = ROLE.get();
        return (role == null || role.isBlank()) ? "ADMIN" : role;
    }

    public static String currentTraceparent() {
        return TRACEPARENT.get();
    }

    public static void clear() {
        TENANT_ID.remove();
        TENANT_LOCKED.remove();
        ROLE.remove();
        TRACEPARENT.remove();
    }
}

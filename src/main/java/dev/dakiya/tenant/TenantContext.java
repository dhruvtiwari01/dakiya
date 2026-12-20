package dev.dakiya.tenant;
import java.util.UUID;
public final class TenantContext {
    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();
    private TenantContext() { }
    public static UUID requireTenantId() {
        UUID id = CURRENT.get();
        if (id == null) throw new IllegalStateException("No authenticated tenant");
        return id;
    }
    static void set(UUID id) { CURRENT.set(id); }
    static void clear() { CURRENT.remove(); }
}

package edu.wif3006.auth;

import java.util.EnumSet;
import java.util.Set;

import static edu.wif3006.auth.Permission.*;

/** Workspace role hierarchy and permission mapping for RBAC (UC-1.3). */
public enum Role {
    OWNER(EnumSet.allOf(Permission.class)),
    ADMIN(EnumSet.of(MANAGE_MEMBERS, MANAGE_INVITES, VIEW_ACTIVITY_LOG, EDIT_CONTENT, VIEW_CONTENT)),
    MEMBER(EnumSet.of(EDIT_CONTENT, VIEW_CONTENT)),
    GUEST(EnumSet.of(VIEW_CONTENT));

    private final Set<Permission> permissions;

    Role(Set<Permission> permissions) {
        this.permissions = Set.copyOf(permissions);
    }

    public Set<Permission> permissions() {
        return permissions;
    }

    public boolean has(Permission permission) {
        return permissions.contains(permission);
    }

    /** Only OWNER can assign/remove OWNER or ADMIN; ADMIN manages MEMBER and GUEST only. */
    public boolean canManageTarget(Role target) {
        if (this == OWNER) {
            return true;
        }
        if (this == ADMIN) {
            return target == MEMBER || target == GUEST;
        }
        return false;
    }
}

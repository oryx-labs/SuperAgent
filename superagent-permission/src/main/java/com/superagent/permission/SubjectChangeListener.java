package com.superagent.permission;

import com.superagent.core.permission.SubjectChanged;
import com.superagent.core.tenant.EmployeeLeft;
import com.superagent.core.user.PasswordChanged;
import com.superagent.core.user.RolesChanged;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Identity changes take effect on permission decisions at once: the company's cached rules and the allows its own
 * permission system gave are dropped (docs/superagent-permission.html §13.4).
 */
@Component
public class SubjectChangeListener {

    private final PermissionService permissions;

    public SubjectChangeListener(PermissionService permissions) {
        this.permissions = permissions;
    }

    @EventListener
    public void onSubjectChanged(SubjectChanged changed) {
        permissions.invalidate(changed.companyId());
    }

    @EventListener
    public void onLeft(EmployeeLeft left) {
        permissions.invalidate(left.companyId());
    }

    @EventListener
    public void onRolesChanged(RolesChanged changed) {
        permissions.invalidate(changed.companyId());
    }

    @EventListener
    public void onPasswordChanged(PasswordChanged changed) {
        permissions.invalidate(changed.companyId());
    }
}

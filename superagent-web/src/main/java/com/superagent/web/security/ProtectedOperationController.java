package com.superagent.web.security;

import com.superagent.api.ApiResponse;
import com.superagent.core.error.ConflictException;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.security.ProtectedOperation;
import com.superagent.platform.security.ProtectedOperations;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * Protected external operations waiting for a person (docs/superagent-agent-security.html §5.4): the delegate the
 * operation belongs to (or an admin) confirms it, and the agent may retry the same call afterwards.
 */
@RestController
public class ProtectedOperationController {

    private final ProtectedOperations operations;

    public ProtectedOperationController(ProtectedOperations operations) {
        this.operations = operations;
    }

    @PostMapping("/api/v1/protected-operations/{id}/approve")
    public ApiResponse<ProtectedOperation> approve(@PathVariable String id, Authentication auth) {
        ProtectedOperation op = operations.find(id)
                .orElseThrow(() -> new NotFoundException("操作记录不存在：" + id));
        boolean admin = auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_OWNER".equals(a.getAuthority()));
        if (!admin && (auth == null || !Objects.equals(op.userId(), auth.getName()))) {
            throw new ForbiddenException("只有发起人或管理员可以确认这个操作");
        }
        if (!ProtectedOperation.PENDING_APPROVAL.equals(op.status())) {
            throw new ConflictException("这个操作不在待确认状态：" + op.status());
        }
        if (!operations.approve(id, auth.getName())) {
            throw new ConflictException("这个操作已经被处理过了");
        }
        return ApiResponse.ok(operations.find(id).orElse(op));
    }
}

package com.superagent.web.companymcp;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.companymcp.CompanyMcpDtos;
import com.superagent.companymcp.CompanyMcpConfirmations;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Confirmation cards for company MCP write / destructive calls (docs/superagent-company-mcp.html §5.10): the
 * initiator sees the pending ones in their chat or on the task page and confirms or cancels them. Any signed-in
 * user; only the person who asked for the call sees and decides it.
 */
@RestController
public class CompanyMcpConfirmationController {

    private final CompanyMcpConfirmations confirmations;

    public CompanyMcpConfirmationController(CompanyMcpConfirmations confirmations) {
        this.confirmations = confirmations;
    }

    @GetMapping(ApiPaths.COMPANY_MCP_CONFIRMATIONS)
    public ApiResponse<List<CompanyMcpDtos.Confirmation>> pending(@RequestParam(required = false) String agentId,
                                                                    @RequestParam(required = false) String taskId,
                                                                    Authentication auth) {
        return ApiResponse.ok(confirmations.pending(auth.getName(), agentId, taskId));
    }

    @PostMapping(ApiPaths.COMPANY_MCP_CONFIRMATIONS + "/{id}/confirm")
    public ApiResponse<CompanyMcpDtos.Confirmation> confirm(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(confirmations.confirm(id, auth.getName()));
    }

    @PostMapping(ApiPaths.COMPANY_MCP_CONFIRMATIONS + "/{id}/cancel")
    public ApiResponse<CompanyMcpDtos.Confirmation> cancel(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(confirmations.cancel(id, auth.getName()));
    }
}

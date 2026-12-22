package com.superagent.web.companymcp;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.companymcp.CompanyMcpDtos;
import com.superagent.companymcp.CompanyMcpConnections;
import com.superagent.companymcp.CompanyMcpOAuthException;
import com.superagent.companymcp.CompanyMcpOAuthService;
import com.superagent.web.integration.AppUrl;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * An employee's own connection (personal token or OAuth) to a company MCP system, shown on the Connectors page
 * (docs/superagent-company-mcp.html §5.5, §16.4). Any signed-in user; each sets, authorizes or removes only their
 * own credential. The OAuth endpoints are full-page browser navigations, so every outcome is a 302 back to the app
 * with a query flag the UI surfaces — never a JSON error page.
 */
@RestController
public class CompanyMcpConnectionController {

    private final CompanyMcpConnections connections;
    private final CompanyMcpOAuthService oauth;
    private final AppUrl appUrl;

    public CompanyMcpConnectionController(CompanyMcpConnections connections, CompanyMcpOAuthService oauth,
                                          AppUrl appUrl) {
        this.connections = connections;
        this.oauth = oauth;
        this.appUrl = appUrl;
    }

    @GetMapping(ApiPaths.COMPANY_MCP_CONNECTIONS)
    public ApiResponse<List<CompanyMcpDtos.Connection>> list(Authentication auth) {
        return ApiResponse.ok(connections.list(auth.getName()));
    }

    @PutMapping(ApiPaths.COMPANY_MCP_CONNECTIONS + "/{id}/token")
    public ApiResponse<CompanyMcpDtos.Connection> connect(@PathVariable String id,
                                                          @RequestBody Map<String, String> body,
                                                          Authentication auth) {
        return ApiResponse.ok(connections.connect(id, auth.getName(), body == null ? null : body.get("token")));
    }

    @DeleteMapping(ApiPaths.COMPANY_MCP_CONNECTIONS + "/{id}/token")
    public ApiResponse<CompanyMcpDtos.Connection> disconnect(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(connections.disconnect(id, auth.getName()));
    }

    @GetMapping(ApiPaths.COMPANY_MCP_CONNECTIONS + "/{id}/oauth/authorize")
    public ResponseEntity<Void> authorize(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        try {
            return redirect(oauth.authorizeUrl(id, auth.getName(), appUrl.base(request)));
        } catch (CompanyMcpOAuthException e) {
            return redirect(appReturn("connect_error", e.code()));
        }
    }

    @GetMapping(CompanyMcpOAuthService.CALLBACK_PATH)
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code,
                                         @RequestParam(required = false) String state,
                                         @RequestParam(required = false) String error,
                                         Authentication auth) {
        if (error != null && !error.isBlank()) {
            return redirect(appReturn("connect_error", error));
        }
        try {
            oauth.callback(code, state, auth.getName());
            return redirect(appReturn("connected", "company_mcp"));
        } catch (CompanyMcpOAuthException e) {
            return redirect(appReturn("connect_error", e.code()));
        }
    }

    private ResponseEntity<Void> redirect(String location) {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location)).build();
    }

    /** Back into the app, relative so it lands on whatever host the browser used. */
    private String appReturn(String key, String value) {
        return "/?" + key + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8) + "#connectors";
    }
}

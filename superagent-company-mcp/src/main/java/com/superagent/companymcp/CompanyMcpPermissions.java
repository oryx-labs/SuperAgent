package com.superagent.companymcp;

import com.superagent.core.companymcp.CompanyMcpOperation;
import com.superagent.core.permission.ResourceRef;
import com.superagent.permission.DefaultPolicy;
import com.superagent.permission.RelationResolver;
import com.superagent.permission.ResourceType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

/**
 * Company MCP tools as permission resources (docs/superagent-company-mcp.html §5.6): type {@code company_mcp.tool},
 * action {@code invoke}, attributes {@code systemId / risk / enabled}. The default is the risk default: a read
 * tool the administrator enabled is open to every member, a write or destructive tool is closed until a rule allows
 * it; a tool that isn't enabled is closed. Deny rules always win over allows. Rules are the same table the permission
 * module keeps, so a company on its own permission system (external PDP) has them decided there.
 */
@Configuration(proxyBeanMethods = false)
public class CompanyMcpPermissions {

    public static final String TYPE = "company_mcp.tool";
    public static final String INVOKE = "invoke";

    @Bean
    ResourceType companyMcpToolResourceType() {
        return new ResourceType(TYPE, Set.of(INVOKE), Set.of(), RelationResolver.NONE,
                CompanyMcpPermissions::defaultPolicy, null);
    }

    static DefaultPolicy.Outcome defaultPolicy(com.superagent.core.permission.Subject subject, String action,
                                               ResourceRef resource, String relation,
                                               java.util.Map<String, Object> context) {
        Object enabled = resource.attributes().get("enabled");
        boolean on = Boolean.TRUE.equals(enabled) || "true".equalsIgnoreCase(String.valueOf(enabled));
        if (!on) {
            return DefaultPolicy.Outcome.DENY;
        }
        Object risk = resource.attributes().get("risk");
        return CompanyMcpOperation.RISK_READ.equals(String.valueOf(risk))
                ? DefaultPolicy.Outcome.ALLOW : DefaultPolicy.Outcome.DENY;
    }
}

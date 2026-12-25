package com.superagent.platform.connector;

import com.superagent.core.permission.Decision;
import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.core.security.AgentAction;
import com.superagent.permission.DefaultPolicy;
import com.superagent.permission.PermissionRequired;
import com.superagent.permission.PermissionService;
import com.superagent.permission.RelationResolver;
import com.superagent.permission.ResourceType;
import com.superagent.permission.SubjectResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;
import java.util.Set;

/**
 * External connector tools as permission resources (docs/superagent-agent-security.html §5.4, M4): type
 * {@code connector_tool}, action {@code invoke}. The default is the safe one: a read tool is open to every member,
 * a write tool is closed until a rule allows it. Rules can narrow any tool and allow a write one. The obligation
 * list comes back with the decision and is enforced by {@link ConnectorProxy}: {@code max_result_bytes} truncates,
 * {@code require_confirm} and any unknown obligation refuse.
 */
@Configuration(proxyBeanMethods = false)
public class ConnectorToolPermissions {

    public static final String TYPE = "connector_tool";
    public static final String INVOKE = "invoke";

    private ObjectProvider<PermissionService> permissions;
    private ObjectProvider<SubjectResolver> subjects;

    @Autowired
    void wire(ObjectProvider<PermissionService> permissions, ObjectProvider<SubjectResolver> subjects) {
        this.permissions = permissions;
        this.subjects = subjects;
    }

    @Bean
    ResourceType connectorToolResourceType() {
        return new ResourceType(TYPE, Set.of(INVOKE), Set.of(), RelationResolver.NONE,
                ConnectorToolPermissions::defaultPolicy, null);
    }

    static DefaultPolicy.Outcome defaultPolicy(Subject subject, String action, ResourceRef resource, String relation,
                                               Map<String, Object> context) {
        Object access = resource.attributes().get("access");
        return AgentAction.READ.equals(String.valueOf(access))
                ? DefaultPolicy.Outcome.ALLOW : DefaultPolicy.Outcome.DENY;
    }

    /**
     * The decision for invoking {@code tool} of {@code connectorId} as {@code access} (read or write). Without a
     * permission engine the call is denied unless the install explicitly says it has no permission module.
     */
    public Decision decide(String user, String agentId, String connectorId, String tool, String access) {
        PermissionService engine = permissions == null ? null : permissions.getIfAvailable();
        SubjectResolver resolver = subjects == null ? null : subjects.getIfAvailable();
        if (engine == null || resolver == null) {
            return PermissionRequired.required()
                    ? Decision.deny(Decision.SOURCE_BUILTIN, "权限引擎不可用，默认拒绝", null)
                    : Decision.allow(Decision.SOURCE_BUILTIN, "未部署权限模块", null);
        }
        Subject subject;
        try {
            subject = resolver.resolve(user, agentId);
        } catch (RuntimeException e) {
            return Decision.deny(Decision.SOURCE_BUILTIN, "无法确认发起人身份", null);
        }
        Map<String, Object> attributes = Map.of("connector", connectorId, "tool", tool, "access", access);
        return engine.check(new PermissionRequest(subject, INVOKE,
                new ResourceRef(TYPE, connectorId + "/" + tool, attributes), Map.of()));
    }
}

package com.superagent.knowledge;

import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.permission.DefaultPolicy;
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
import java.util.function.Supplier;

/**
 * Knowledge bases as permission resources (docs/superagent-permission.html §5.5): type {@code knowledge_base},
 * actions {@code view} (see it, search it, authorise it, narrow an Agent / project to it) and {@code manage} (create,
 * change, delete, test). The resource is the knowledge base itself (its id), or {@code company} for the company-wide
 * layer (creating a new base). There is no per-base relation: the default is what knowledge bases always did — every
 * member views, administrators manage — and rules or the company's own permission system can only narrow it.
 */
@Configuration(proxyBeanMethods = false)
public class KnowledgeBasePermissions {

    public static final String TYPE = "knowledge_base";
    public static final String VIEW = "view";
    public static final String MANAGE = "manage";

    /** The resource id standing for the company-wide layer (creating a knowledge base). */
    public static final String LAYER = "company";

    private Supplier<PermissionService> permissions = () -> null;
    private Supplier<SubjectResolver> subjects = () -> null;

    @Autowired
    void wire(ObjectProvider<PermissionService> permissions, ObjectProvider<SubjectResolver> subjects) {
        this.permissions = permissions::getIfAvailable;
        this.subjects = subjects::getIfAvailable;
    }

    /** Without Spring (tests). */
    public void useEngine(PermissionService permissions, SubjectResolver subjects) {
        this.permissions = () -> permissions;
        this.subjects = () -> subjects;
    }

    @Bean
    ResourceType knowledgeBaseResourceType() {
        return new ResourceType(TYPE, Set.of(VIEW, MANAGE), Set.of(), RelationResolver.NONE,
                KnowledgeBasePermissions::defaultPolicy, null);
    }

    /** Whether {@code user} may {@code action} the knowledge base {@code baseId} (or {@link #LAYER}). */
    public boolean permits(String user, String baseId, String action) {
        PermissionService engine = permissions.get();
        SubjectResolver resolver = subjects.get();
        if (engine == null || resolver == null) {
            // Missing engine: denied unless the install explicitly says it has no permission module.
            return !com.superagent.permission.PermissionRequired.required();
        }
        if (user == null || baseId == null) {
            return false;
        }
        Subject subject;
        try {
            subject = resolver.resolve(user);
        } catch (RuntimeException e) {
            return false; // without the person's roles and groups, a rule denying them couldn't apply
        }
        ResourceRef resource = new ResourceRef(TYPE, baseId);
        if (defaultPolicy(subject, action, resource, null, Map.of()) != DefaultPolicy.Outcome.ALLOW) {
            return false;
        }
        return engine.check(new PermissionRequest(subject, action, resource)).allowed();
    }

    /** Everybody in the company views; administrators (and the owner) manage. */
    static DefaultPolicy.Outcome defaultPolicy(Subject subject, String action, ResourceRef resource, String relation,
                                               Map<String, Object> context) {
        if (VIEW.equals(action)) {
            return subject.roles().isEmpty() ? DefaultPolicy.Outcome.DENY : DefaultPolicy.Outcome.ALLOW;
        }
        if (MANAGE.equals(action)) {
            return subject.roles().contains("ADMIN") || subject.roles().contains("OWNER")
                    ? DefaultPolicy.Outcome.ALLOW : DefaultPolicy.Outcome.DENY;
        }
        return DefaultPolicy.Outcome.DENY;
    }
}

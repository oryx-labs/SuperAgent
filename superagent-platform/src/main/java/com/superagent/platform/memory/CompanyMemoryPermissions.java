package com.superagent.platform.memory;

import com.superagent.core.permission.PermissionRequest;
import com.superagent.core.permission.ResourceRef;
import com.superagent.core.permission.Subject;
import com.superagent.core.tenant.TenantContext;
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
 * Company memory as a permission resource (docs/superagent-permission.html §5.5): type {@code company_memory},
 * actions {@code read} (the summary every agent carries and the search hits) and {@code write} (curating facts).
 * The resource is the company itself. The default is what it always did: every member reads, administrators write;
 * rules or the company's own permission system can only narrow that (the role check on the admin API stays).
 */
@Configuration(proxyBeanMethods = false)
public class CompanyMemoryPermissions {

    public static final String TYPE = "company_memory";
    public static final String READ = "read";
    public static final String WRITE = "write";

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
    ResourceType companyMemoryResourceType() {
        return new ResourceType(TYPE, Set.of(READ, WRITE), Set.of(), RelationResolver.NONE,
                CompanyMemoryPermissions::defaultPolicy, null);
    }

    /**
     * Whether {@code user} may {@code action} the current company's memory. What the default allows is the ceiling;
     * the company's permissions can only take away from it.
     */
    public boolean permits(String user, String action) {
        if (user == null) {
            return false;
        }
        PermissionService engine = permissions.get();
        SubjectResolver resolver = subjects.get();
        if (engine == null || resolver == null) {
            // Missing engine: denied unless the install explicitly says it has no permission module.
            return !com.superagent.permission.PermissionRequired.required();
        }
        String company = TenantContext.current().orElse(null);
        if (company == null) {
            return false;
        }
        Subject subject;
        try {
            subject = resolver.resolve(user);
        } catch (RuntimeException e) {
            return false; // without the person's roles and groups, a rule denying them couldn't apply
        }
        ResourceRef resource = new ResourceRef(TYPE, company);
        if (defaultPolicy(subject, action, resource, null, Map.of()) != DefaultPolicy.Outcome.ALLOW) {
            return false;
        }
        return engine.check(new PermissionRequest(subject, action, resource)).allowed();
    }

    /** Everybody in the company reads; administrators (and the owner) write. */
    static DefaultPolicy.Outcome defaultPolicy(Subject subject, String action, ResourceRef resource, String relation,
                                               Map<String, Object> context) {
        if (READ.equals(action)) {
            return subject.roles().isEmpty() ? DefaultPolicy.Outcome.DENY : DefaultPolicy.Outcome.ALLOW;
        }
        if (WRITE.equals(action)) {
            return subject.roles().contains("ADMIN") || subject.roles().contains("OWNER")
                    ? DefaultPolicy.Outcome.ALLOW : DefaultPolicy.Outcome.DENY;
        }
        return DefaultPolicy.Outcome.DENY;
    }
}

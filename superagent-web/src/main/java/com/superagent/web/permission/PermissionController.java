package com.superagent.web.permission;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.permission.PermissionDtos;
import com.superagent.core.org.Department;
import com.superagent.core.org.OrgStore;
import com.superagent.core.permission.PermissionProviderConfig;
import com.superagent.core.permission.PermissionRule;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import com.superagent.permission.PermissionAdminService;
import com.superagent.permission.ResourceType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The company's permission source, built-in rules and the simulator. Admin-only: {@code SecurityConfig} guards
 * {@code /api/v1/admin/**}, and every handler checks the role again so a change to the path rules can't open these.
 * The company comes from the signed-in admin.
 */
@RestController
public class PermissionController {

    private final PermissionAdminService admin;
    private final UserStore users;
    private final OrgStore org;

    public PermissionController(PermissionAdminService admin, UserStore users, OrgStore org) {
        this.admin = admin;
        this.users = users;
        this.org = org;
    }

    @GetMapping(ApiPaths.ADMIN_PERMISSION + "/provider")
    public ApiResponse<PermissionDtos.Provider> provider(Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(view(admin.provider(), admin.externalStatus()));
    }

    @PutMapping(ApiPaths.ADMIN_PERMISSION + "/provider")
    public ApiResponse<PermissionDtos.Provider> saveProvider(@RequestBody PermissionDtos.ProviderUpdate body,
                                                             Authentication auth) {
        requireAdmin(auth);
        if (body == null) {
            throw new IllegalArgumentException("缺少权限来源");
        }
        var saved = admin.saveProvider(new PermissionAdminService.ProviderInput(body.mode(), body.endpoint(),
                body.authType(), body.secret(), body.timeoutMs(), body.cacheTtlMs(), body.allowPrivate(),
                body.mappedIds(), body.localDeny(), body.preset(), body.tokenUrl(), body.clientId(),
                body.scope()), actor(auth));
        return ApiResponse.ok(view(saved, admin.externalStatus()));
    }

    /** One sample call to the saved company permission system, as the signed-in admin; nothing is carried out. */
    @PostMapping(ApiPaths.ADMIN_PERMISSION + "/provider/test")
    public ApiResponse<PermissionDtos.TestResult> testProvider(Authentication auth) {
        requireAdmin(auth);
        var d = admin.testExternal(auth.getName());
        return ApiResponse.ok(new PermissionDtos.TestResult(d.allowed(), d.reason(),
                d.obligations().stream().map(o -> o.type()).toList()));
    }

    @GetMapping(ApiPaths.ADMIN_PERMISSION + "/resource-types")
    public ApiResponse<List<PermissionDtos.ResourceType>> resourceTypes(Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(admin.resourceTypes().stream().map(PermissionController::view).toList());
    }

    @GetMapping(ApiPaths.ADMIN_PERMISSION + "/rules")
    public ApiResponse<List<PermissionDtos.Rule>> rules(Authentication auth) {
        requireAdmin(auth);
        Names names = names();
        return ApiResponse.ok(admin.rules().stream().map(r -> view(r, names)).toList());
    }

    @PostMapping(ApiPaths.ADMIN_PERMISSION + "/rules")
    public ApiResponse<PermissionDtos.Rule> create(@RequestBody PermissionDtos.RuleInput body, Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(view(admin.createRule(input(body), actor(auth)), names()));
    }

    @PutMapping(ApiPaths.ADMIN_PERMISSION + "/rules/{id}")
    public ApiResponse<PermissionDtos.Rule> update(@PathVariable String id, @RequestBody PermissionDtos.RuleInput body,
                                                   Authentication auth) {
        requireAdmin(auth);
        return ApiResponse.ok(view(admin.updateRule(id, input(body), actor(auth)), names()));
    }

    @DeleteMapping(ApiPaths.ADMIN_PERMISSION + "/rules/{id}")
    public ApiResponse<Void> delete(@PathVariable String id, Authentication auth) {
        requireAdmin(auth);
        admin.deleteRule(id, actor(auth));
        return ApiResponse.empty();
    }

    /** The company's built-in rules as a portable pack (to copy to another company, or keep as a backup). */
    @GetMapping(ApiPaths.ADMIN_PERMISSION + "/policy/export")
    public ApiResponse<PermissionDtos.PolicyPack> exportPolicy(Authentication auth) {
        requireAdmin(auth);
        List<PermissionDtos.RuleInput> rules = admin.exportPolicy().stream()
                .map(r -> new PermissionDtos.RuleInput(r.resourceType(), r.action(), r.resourceId(), r.subjectType(),
                        r.subjectId(), r.effect(), r.condition()))
                .toList();
        return ApiResponse.ok(new PermissionDtos.PolicyPack(PermissionAdminService.POLICY_VERSION,
                java.time.Instant.now().toString(), rules));
    }

    /** Adds the pack's rules to the company's; identical rules are skipped, nothing is deleted. */
    @PostMapping(ApiPaths.ADMIN_PERMISSION + "/policy/import")
    public ApiResponse<PermissionDtos.PolicyImport> importPolicy(@RequestBody PermissionDtos.PolicyPack pack,
                                                                 Authentication auth) {
        requireAdmin(auth);
        if (pack == null) {
            throw new IllegalArgumentException("缺少规则包");
        }
        var result = admin.importPolicy(pack.version(), pack.rules() == null ? List.of() : pack.rules().stream()
                .map(PermissionController::input).toList(), actor(auth));
        return ApiResponse.ok(new PermissionDtos.PolicyImport(result.imported(), result.skipped()));
    }

    /** What would be decided; nothing is carried out. */
    @PostMapping(ApiPaths.ADMIN_PERMISSION + "/check")
    public ApiResponse<PermissionDtos.CheckResult> check(@RequestBody PermissionDtos.CheckRequest body,
                                                         Authentication auth) {
        requireAdmin(auth);
        if (body == null || body.userId() == null || body.userId().isBlank()) {
            throw new IllegalArgumentException("请选择员工");
        }
        PermissionAdminService.Simulation s = admin.simulate(body.userId(), body.agentId(), body.resourceType(),
                body.resourceId(), body.action(), body.attributes() == null ? Map.of() : body.attributes());
        var subject = new PermissionDtos.SubjectView(s.subject().userId(), s.subject().agentId(),
                List.copyOf(s.subject().roles()), List.copyOf(s.subject().departments()),
                List.copyOf(s.subject().groups()), List.copyOf(s.subject().externalIds().keySet()));
        return ApiResponse.ok(new PermissionDtos.CheckResult(s.decision().allowed(), s.decision().reason(),
                s.decision().source(), s.decision().ruleId(), subject));
    }

    private static PermissionAdminService.RuleInput input(PermissionDtos.RuleInput b) {
        if (b == null) {
            throw new IllegalArgumentException("缺少规则内容");
        }
        return new PermissionAdminService.RuleInput(b.resourceType(), b.action(), b.resourceId(), b.subjectType(),
                b.subjectId(), b.effect(), b.condition());
    }

    private static PermissionDtos.Provider view(PermissionProviderConfig c, com.superagent.permission.ExternalPdpClient.Status st) {
        return new PermissionDtos.Provider(c.mode(), PermissionAdminService.mappedIds(c),
                PermissionAdminService.MAPPABLE_IDS.stream().sorted().toList(), c.updatedBy(), c.updatedAt(),
                c.endpoint(), c.authType(), PermissionAdminService.secretSet(c), c.timeoutMs(), c.cacheTtlMs(),
                c.allowPrivate(), c.localDeny(), new PermissionDtos.ExternalStatus(st.open(), st.consecutiveFailures(),
                st.lastError(), st.lastErrorAt()), c.presetOrDefault(), c.tokenUrl(), c.clientId(), c.scope());
    }

    private static PermissionDtos.ResourceType view(ResourceType t) {
        return new PermissionDtos.ResourceType(t.type(), t.actions().stream().sorted().toList(),
                t.relations().stream().sorted().toList(), t.knownResources());
    }

    private record Names(Map<String, String> users, Map<String, String> departments) {
    }

    private Names names() {
        Map<String, String> u = users.listUsers().stream().collect(Collectors.toMap(User::id,
                x -> x.displayName() == null || x.displayName().isBlank() ? x.username() : x.displayName(), (a, b) -> a));
        Map<String, String> d = org.departments().stream().collect(Collectors.toMap(Department::id, Department::name,
                (a, b) -> a));
        return new Names(u, d);
    }

    private static PermissionDtos.Rule view(PermissionRule r, Names names) {
        String name = switch (r.subjectType()) {
            case PermissionRule.SUBJECT_USER -> names.users().get(r.subjectId());
            case PermissionRule.SUBJECT_DEPARTMENT -> names.departments().get(r.subjectId());
            default -> null;
        };
        return new PermissionDtos.Rule(r.id(), r.resourceType(), r.action(), r.resourceId(), r.subjectType(),
                r.subjectId(), name, r.effect(), r.createdBy(), r.createdAt(), r.updatedAt(), r.condition());
    }

    public static void requireAdmin(Authentication auth) {
        boolean admin = auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        if (!admin) {
            throw new com.superagent.core.error.ForbiddenException("只有管理员可以管理权限");
        }
    }

    private static String actor(Authentication auth) {
        return auth == null ? null : auth.getName();
    }
}

package com.superagent.platform.org;

import com.superagent.api.org.OrgPendingMemberDto;
import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.org.PendingMember;
import com.superagent.core.org.PendingMemberStore;
import com.superagent.core.user.User;
import com.superagent.core.user.UserIdentity;
import com.superagent.core.user.UserIdentityStore;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * People the directory has and no account exists for yet. A sync only records them; an administrator activates
 * them here, which creates the account with the departments, title and manager the directory saw.
 */
@Service
public class OrgPendingService {

    private final PendingMemberStore pending;
    private final OrgStore store;
    private final UserStore users;
    private final OrgSuiteService suite;
    private final UserIdentityStore identities;
    private com.superagent.core.sandbox.SandboxOwners sandboxes; // null in tests: no persistent sandboxes

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSandboxes(com.superagent.core.sandbox.SandboxOwners sandboxes) {
        this.sandboxes = sandboxes;
    }

    public OrgPendingService(PendingMemberStore pending, OrgStore store, UserStore users, OrgSuiteService suite,
                             UserIdentityStore identities) {
        this.pending = pending;
        this.store = store;
        this.users = users;
        this.suite = suite;
        this.identities = identities;
    }

    /** Everyone waiting from the chosen suite, as the organisation page lists them. */
    public List<OrgPendingMemberDto> list() {
        String provider = suite.provider();
        if (provider == null) {
            return List.of();
        }
        Map<String, String> departmentNames = departmentNames(provider);
        Map<String, String> names = new HashMap<>();
        users.listUsers().forEach(u -> names.put(u.externalId(), label(u)));
        List<PendingMember> rows = pending.list().stream().filter(p -> provider.equals(p.provider())).toList();
        Map<String, String> waiting = new HashMap<>();
        rows.forEach(p -> waiting.put(key(p), p.name()));
        List<OrgPendingMemberDto> out = new ArrayList<>();
        for (PendingMember p : rows) {
            List<String> departments = p.departmentExternalIds().stream()
                    .map(departmentNames::get).filter(Objects::nonNull).toList();
            String manager = managerName(p, names, waiting);
            out.add(new OrgPendingMemberDto(p.id(), p.name(), p.phone(), p.title(), departments, manager, p.addedAt()));
        }
        return List.copyOf(out);
    }

    /**
     * Creates the accounts for {@code ids} (empty or null: everyone waiting) and returns how many were made. A person
     * who already has an account, or a row from another suite, is skipped.
     */
    public int activate(List<String> ids) {
        String provider = suite.provider();
        if (provider == null) {
            return 0;
        }
        Set<String> wanted = ids == null || ids.isEmpty() ? null : new HashSet<>(ids);
        Map<String, String> departmentIds = new HashMap<>();
        store.departments().stream().filter(d -> provider.equals(d.provider()))
                .forEach(d -> departmentIds.put(d.externalId(), d.id()));
        int created = 0;
        for (PendingMember p : pending.list()) {
            if (!provider.equals(p.provider()) || (wanted != null && !wanted.contains(p.id()))) {
                continue;
            }
            activate(p, departmentIds);
            created++;
        }
        return created;
    }

    private void activate(PendingMember p, Map<String, String> departmentIds) {
        String externalId = p.provider() + ":" + p.externalId();
        User user = users.findByExternalId(externalId).orElse(null);
        if (user == null) {
            String phone = p.phone() != null && p.phone().startsWith("+")
                    && !users.phoneInUse(p.phone(), null) ? p.phone() : null;
            Instant now = Instant.now();
            user = users.save(new User(UUID.randomUUID().toString(), username(p.provider(), p.externalId()), p.name(),
                    Set.of("USER"), true, null, phone, externalId, UserSource.DIRECTORY, now, now));
            if (sandboxes != null) {
                sandboxes.assignPersonal(user.id());
            }
            User created = user;
            List<DepartmentMember> rows = new ArrayList<>();
            for (String external : p.departmentExternalIds()) {
                String id = departmentIds.get(external);
                if (id != null && rows.stream().noneMatch(m -> m.departmentId().equals(id))) {
                    rows.add(new DepartmentMember(created.id(), id, rows.isEmpty(), p.title()));
                }
            }
            store.setMemberships(created.id(), rows);
            if (p.managerExternalId() != null) {
                String manager = p.provider() + ":" + p.managerExternalId();
                users.findByExternalId(manager).ifPresent(m -> users.save(created.withManager(m.id())));
            }
        }
        User account = user;
        // The account is reached by its directory identity, so turning SSO on for this suite needs no extra step.
        if (identities.find(p.provider(), p.externalId()).isEmpty()
                && identities.listByUser(account.id()).stream().noneMatch(i -> i.provider().equals(p.provider()))) {
            Instant now = Instant.now();
            identities.save(new UserIdentity(account.id(), p.provider(), p.externalId(), p.name(), now, now));
        }
        pending.delete(p.id());
    }

    /** {@code manager}: the account if there is one, else someone still waiting, else none. */
    private static String managerName(PendingMember p, Map<String, String> names, Map<String, String> waiting) {
        if (p.managerExternalId() == null) {
            return null;
        }
        String externalId = p.provider() + ":" + p.managerExternalId();
        String name = names.get(externalId);
        return name != null ? name : waiting.get(p.provider() + "\n" + p.managerExternalId());
    }

    private Map<String, String> departmentNames(String provider) {
        Map<String, String> out = new HashMap<>();
        store.departments().stream().filter(d -> provider.equals(d.provider()))
                .forEach(d -> out.put(d.externalId(), d.name()));
        return out;
    }

    private String username(String provider, String externalId) {
        String base = provider + "_" + externalId.replaceAll("[^A-Za-z0-9_.-]", "");
        String name = base;
        for (int i = 2; users.findByUsername(name).isPresent(); i++) {
            name = base + "_" + i;
        }
        return name;
    }

    private static String key(PendingMember p) {
        return p.provider() + "\n" + p.externalId();
    }

    private static String label(User u) {
        return u.displayName() == null || u.displayName().isBlank() ? u.username() : u.displayName();
    }
}

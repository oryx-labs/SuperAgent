package com.superagent.event.orgsync;

import com.superagent.core.error.BusyException;
import com.superagent.core.error.ConflictException;
import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.org.OrgSyncRun;
import com.superagent.core.org.OrgSyncRunStore;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.PhoneNumbers;
import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import com.superagent.platform.integration.IntegrationService;
import com.superagent.platform.org.OrgSuiteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pulls the chosen office suite's address book into the current company: departments, people and their managers.
 * It only adds and updates what it owns (departments and users that came from the suite) and disables people who
 * have left the suite; hand-kept departments, memberships and managers are left alone, and nothing is deleted.
 */
@Service
public class OrgSyncService {

    private static final Logger log = LoggerFactory.getLogger(OrgSyncService.class);

    private final List<DirectoryClient> clients;
    private final IntegrationService integrations;
    private final OrgSuiteService suite;
    private final OrgStore store;
    private final UserStore users;
    private final OrgSyncRunStore runs;
    private final SystemSettingStore settings;
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    OrgSyncService(List<DirectoryClient> clients, IntegrationService integrations, OrgSuiteService suite,
                   OrgStore store, UserStore users, OrgSyncRunStore runs, SystemSettingStore settings) {
        this.clients = clients;
        this.integrations = integrations;
        this.suite = suite;
        this.store = store;
        this.users = users;
        this.runs = runs;
        this.settings = settings;
    }

    /** Whether this company's scheduled sync should run now. */
    public boolean scheduled() {
        return suite.get().provider() != null && suite.get().autoSync();
    }

    /** Runs one sync for the current company and logs it; a failure is recorded in the run, not thrown. */
    public OrgSyncRun sync() {
        String provider = suite.provider();
        if (provider == null) {
            throw new ConflictException("No office suite is chosen for the organisation");
        }
        String company = TenantContext.require();
        if (!running.add(company)) {
            throw new BusyException("A directory sync is already running");
        }
        Instant started = Instant.now();
        try {
            DirectoryClient client = clients.stream().filter(c -> c.provider().equals(provider)).findFirst()
                    .orElseThrow(() -> new ConflictException("No directory client for " + provider));
            DirectorySnapshot snapshot = client.fetch(integrations);
            int[] counts = apply(provider, snapshot);
            return finish(new OrgSyncRun(UUID.randomUUID().toString(), provider, started, Instant.now(), "ok",
                    snapshot.departments().size(), counts[0], counts[1], counts[2], null));
        } catch (Exception e) {
            log.warn("directory sync ({}) failed for {}: {}", provider, company, e.toString());
            String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return finish(new OrgSyncRun(UUID.randomUUID().toString(), provider, started, Instant.now(), "failed",
                    0, 0, 0, 0, reason.length() > 500 ? reason.substring(0, 500) : reason));
        } finally {
            running.remove(company);
        }
    }

    private OrgSyncRun finish(OrgSyncRun run) {
        runs.save(run);
        settings.put("org.sync.lastAt", run.finishedAt().toString());
        settings.put(OrgSuiteService.SYNC_STATUS, run.status());
        settings.put(OrgSuiteService.SYNC_ERROR, run.error() == null ? "" : run.error());
        if ("ok".equals(run.status())) {
            settings.put("org.sync.added", String.valueOf(run.added()));
            settings.put("org.sync.updated", String.valueOf(run.updated()));
            settings.put(OrgSuiteService.SYNC_DISABLED, String.valueOf(run.disabled()));
        }
        return run;
    }

    /** @return {added, updated, disabled} people */
    private int[] apply(String provider, DirectorySnapshot snapshot) {
        Instant now = Instant.now();
        Map<String, Department> mine = new HashMap<>();
        store.departments().stream().filter(d -> provider.equals(d.provider()))
                .forEach(d -> mine.put(d.externalId(), d));
        Map<String, String> deptIds = new HashMap<>();
        snapshot.departments().forEach(d -> deptIds.put(d.id(),
                mine.containsKey(d.id()) ? mine.get(d.id()).id() : UUID.randomUUID().toString()));
        int order = 0;
        for (DirectorySnapshot.Dept d : snapshot.departments()) {
            Department old = mine.get(d.id());
            store.saveDepartment(new Department(deptIds.get(d.id()), provider, d.id(), d.name(),
                    d.parentId() == null ? null : deptIds.get(d.parentId()), order += 10,
                    old == null ? null : old.managerUserId(), old == null ? now : old.createdAt(), now));
        }
        Set<String> syncedDepartments = new HashSet<>(deptIds.values());
        mine.values().forEach(d -> syncedDepartments.add(d.id()));

        String prefix = provider + ":";
        List<User> everyone = users.listUsers();
        Map<String, User> byExternal = new HashMap<>();
        everyone.stream().filter(u -> u.externalId() != null && u.externalId().startsWith(prefix))
                .forEach(u -> byExternal.put(u.externalId(), u));
        Map<String, List<DepartmentMember>> memberships = new HashMap<>();
        store.memberships().forEach(m -> memberships.computeIfAbsent(m.userId(), k -> new ArrayList<>()).add(m));

        int added = 0;
        int updated = 0;
        Map<String, String> userByExternal = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (DirectorySnapshot.Person p : snapshot.people()) {
            if (!p.active()) {
                continue;
            }
            String phone = phone(p.phone());
            User u = byExternal.get(prefix + p.id());
            if (u == null && phone != null) {
                u = users.findByPhone(phone).orElse(null);
            }
            boolean changed = false;
            if (u == null) {
                u = users.save(new User(UUID.randomUUID().toString(), username(provider, p.id()), p.name(),
                        Set.of("USER"), true, null, phone != null && !users.phoneInUse(phone, null) ? phone : null,
                        prefix + p.id(), UserSource.DIRECTORY, now, now));
                added++;
            } else if (u.source() == UserSource.DIRECTORY && (!u.enabled() || u.leftAt() != null)) {
                u = users.save(u.withEnabled(true).withLeftAt(null));
                changed = true;
            }
            seen.add(u.id());
            userByExternal.put(p.id(), u.id());
            if (syncMemberships(u.id(), p, deptIds, syncedDepartments, memberships.getOrDefault(u.id(), List.of()))) {
                changed = true;
            }
            if (changed && !isNew(u, now)) {
                updated++;
            }
        }
        for (DirectorySnapshot.Person p : snapshot.people()) {
            String userId = userByExternal.get(p.id());
            String managerId = p.managerId() == null ? null : userByExternal.get(p.managerId());
            if (userId == null || managerId == null || managerId.equals(userId)) {
                continue;
            }
            User u = users.findById(userId).orElse(null);
            if (u != null && (u.managerUserId() == null || u.managerUserId().isBlank())) {
                users.save(u.withManager(managerId));
            }
        }
        int disabled = 0;
        for (User u : everyone) {
            if (u.source() == UserSource.DIRECTORY && u.enabled() && u.externalId() != null
                    && u.externalId().startsWith(prefix) && !seen.contains(u.id())) {
                users.save(u.withEnabled(false).withLeftAt(now));
                disabled++;
            }
        }
        return new int[]{added, updated, disabled};
    }

    /** Replaces only the rows in departments this sync owns; hand-made rows stay. */
    private boolean syncMemberships(String userId, DirectorySnapshot.Person p, Map<String, String> deptIds,
                                    Set<String> synced, List<DepartmentMember> current) {
        List<DepartmentMember> keep = current.stream().filter(m -> !synced.contains(m.departmentId())).toList();
        boolean keepsPrimary = keep.stream().anyMatch(DepartmentMember::primary);
        String title = p.title() != null && !p.title().isBlank() ? p.title()
                : current.stream().map(DepartmentMember::title).filter(Objects::nonNull).findFirst().orElse(null);
        List<DepartmentMember> rows = new ArrayList<>(keep);
        boolean first = true;
        for (String ext : p.departmentIds()) {
            String id = deptIds.get(ext);
            if (id != null && rows.stream().noneMatch(m -> m.departmentId().equals(id))) {
                rows.add(new DepartmentMember(userId, id, first && !keepsPrimary, title));
                first = false;
            }
        }
        Set<String> before = new HashSet<>();
        current.forEach(m -> before.add(m.departmentId() + m.primary()));
        Set<String> after = new HashSet<>();
        rows.forEach(m -> after.add(m.departmentId() + m.primary()));
        if (before.equals(after)) {
            return false;
        }
        store.setMemberships(userId, rows);
        return true;
    }

    private static boolean isNew(User u, Instant now) {
        return u.createdAt() != null && u.createdAt().equals(now);
    }

    private static String phone(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return PhoneNumbers.normalize(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String username(String provider, String externalId) {
        String base = provider + "_" + externalId.replaceAll("[^A-Za-z0-9_.-]", "");
        String name = base;
        for (int i = 2; users.findByUsername(name).isPresent(); i++) {
            name = base + "_" + i;
        }
        return name;
    }
}

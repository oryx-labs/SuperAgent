package com.superagent.event.orgsync;

import com.superagent.core.error.BusyException;
import com.superagent.core.error.ConflictException;
import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.org.OrgSyncRun;
import com.superagent.core.org.OrgSyncRunStore;
import com.superagent.core.org.PendingMember;
import com.superagent.core.org.PendingMemberStore;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.PhoneNumbers;
import com.superagent.core.user.User;
import com.superagent.core.user.UserIdentityStore;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import com.superagent.platform.integration.IntegrationService;
import com.superagent.platform.org.OrgSuiteService;
import com.superagent.platform.org.OrgSyncConflictService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
    private final PendingMemberStore pending;
    private final SystemSettingStore settings;
    private com.superagent.core.audit.AuditRecorder audit; // null in tests: nothing to record
    private OrgSyncConflictService conflicts; // null in tests: nothing to detect
    private UserIdentityStore identities; // null in tests: no bound-identity matching
    private org.springframework.context.ApplicationEventPublisher events; // null in tests: nobody told
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    OrgSyncService(List<DirectoryClient> clients, IntegrationService integrations, OrgSuiteService suite,
                   OrgStore store, UserStore users, OrgSyncRunStore runs, PendingMemberStore pending,
                   SystemSettingStore settings) {
        this.clients = clients;
        this.integrations = integrations;
        this.suite = suite;
        this.store = store;
        this.users = users;
        this.runs = runs;
        this.pending = pending;
        this.settings = settings;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAudit(com.superagent.core.audit.AuditRecorder audit) {
        this.audit = audit;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setConflicts(OrgSyncConflictService conflicts) {
        this.conflicts = conflicts;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setIdentities(UserIdentityStore identities) {
        this.identities = identities;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEvents(org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
    }

    /** Whether this company's scheduled sync should run now. */
    public boolean scheduled() {
        return suite.get().provider() != null && suite.get().autoSync();
    }

    /** The last few syncs, newest first, for the history on the sync settings. */
    public List<OrgSyncRun> recent(int limit) {
        return runs.recent(Math.max(1, Math.min(limit, 50)));
    }

    /** Whether a failed automatic sync is due for its next attempt (two retries, backing off). */
    public boolean retryDue() {
        String at = settings.all().get(OrgSuiteService.SYNC_RETRY_AT);
        if (at == null || at.isBlank() || !scheduled() || failures() >= 3) {
            return false;
        }
        try {
            return !Instant.now().isBefore(Instant.parse(at));
        } catch (java.time.format.DateTimeParseException notAStamp) {
            return false;
        }
    }

    private int failures() {
        try {
            return Integer.parseInt(settings.all().getOrDefault(OrgSuiteService.SYNC_FAILURES, "0"));
        } catch (NumberFormatException notANumber) {
            return 0;
        }
    }

    private static java.time.Duration backoff(int failures) {
        return java.time.Duration.ofMinutes(failures == 1 ? 1 : failures == 2 ? 5 : 15);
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
            if (events != null && (run.added() + run.updated() + run.disabled()) > 0) {
                // Departments, phones, emails or accounts changed: permission decisions start afresh.
                events.publishEvent(new com.superagent.core.permission.SubjectChanged(TenantContext.require(), null,
                        "org-sync"));
            }
            settings.put("org.sync.added", String.valueOf(run.added()));
            settings.put("org.sync.updated", String.valueOf(run.updated()));
            settings.put(OrgSuiteService.SYNC_DISABLED, String.valueOf(run.disabled()));
            settings.put(OrgSuiteService.SYNC_FAILURES, "0");
            settings.put(OrgSuiteService.SYNC_RETRY_AT, "");
        } else {
            // An automatic sync that failed gets two more tries, backing off; a hand-run one is not retried.
            int failures = failures() + 1;
            settings.put(OrgSuiteService.SYNC_FAILURES, String.valueOf(failures));
            settings.put(OrgSuiteService.SYNC_RETRY_AT, failures < 3 && suite.get().autoSync()
                    ? run.finishedAt().plus(backoff(failures)).toString() : "");
        }
        if (audit != null) {
            audit.record(com.superagent.core.audit.AuditRecorder.SYSTEM, "org.sync", "org", run.provider(),
                    run.provider(), "status=" + run.status() + "; added=" + run.added() + "; updated=" + run.updated()
                            + "; disabled=" + run.disabled() + (run.error() == null ? "" : "; error=" + run.error()));
        }
        return run;
    }

    /** @return {added, updated, disabled} people */
    private int[] apply(String provider, DirectorySnapshot snapshot) {
        Instant now = Instant.now();
        if (conflicts != null) {
            conflicts.clearOpen(provider);
        }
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
        Map<String, User> byName = new HashMap<>();
        everyone.stream().filter(u -> u.displayName() != null && !u.displayName().isBlank())
                .forEach(u -> byName.putIfAbsent(u.displayName().strip().toLowerCase(java.util.Locale.ROOT), u));
        Set<String> activePeople = new HashSet<>();
        snapshot.people().stream().filter(DirectorySnapshot.Person::active).forEach(p -> activePeople.add(p.id()));

        int added = 0;
        int updated = 0;
        Map<String, PendingMember> waiting = new LinkedHashMap<>();
        pending.deleteExceptProvider(provider);
        pending.list().stream().filter(p -> provider.equals(p.provider()))
                .forEach(p -> waiting.put(p.externalId(), p));
        Map<String, String> userByExternal = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (DirectorySnapshot.Person p : snapshot.people()) {
            if (!p.active()) {
                continue;
            }
            String phone = phone(p.phone());
            String email = email(p.email());
            User u = byExternal.get(prefix + p.id());
            if (u == null && phone != null) {
                u = users.findByPhone(phone).orElse(null);
            }
            if (u == null && email != null) {
                u = users.findByEmail(email).orElse(null);
            }
            if (u == null && identities != null) {
                u = identities.find(provider, p.id()).flatMap(id -> users.findById(id.userId())).orElse(null);
            }
            detect(provider, p, phone, u, byName, activePeople, deptIds);
            if (u == null) {
                // No account: the directory only puts them on the waiting list; an administrator activates them.
                PendingMember waitingAlready = waiting.remove(p.id());
                pending.save(new PendingMember(waitingAlready == null ? UUID.randomUUID().toString() : waitingAlready.id(),
                        provider, p.id(), p.name(), phone, p.title(), p.departmentIds(), p.managerId(),
                        waitingAlready == null ? now : waitingAlready.addedAt(), now));
                if (waitingAlready == null) {
                    added++;
                }
                continue;
            }
            waiting.remove(p.id());
            boolean changed = false;
            if (u.source() == UserSource.DIRECTORY && (!u.enabled() || u.leftAt() != null)) {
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
        // What the directory no longer has, or now has an account for, leaves the waiting list.
        waiting.values().forEach(p -> pending.delete(p.id()));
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
                if (events != null) {
                    // Offboarding: the handover and session rules hear about it the same way as a deleted account.
                    events.publishEvent(new com.superagent.core.tenant.EmployeeLeft(TenantContext.require(), u.id()));
                }
            }
        }
        return new int[]{added, updated, disabled};
    }

    /**
     * A person with no account is left for an administrator either way; what makes it a conflict is the directory
     * disagreeing with the existing company data, so they can decide instead of guessing.
     */
    private void detect(String provider, DirectorySnapshot.Person p, String phone, User matched,
                        Map<String, User> byName, Set<String> activePeople, Map<String, String> deptIds) {
        if (conflicts == null) {
            return;
        }
        User same = matched != null || p.name() == null || p.name().isBlank()
                ? null : byName.get(p.name().strip().toLowerCase(java.util.Locale.ROOT));
        if (same != null) {
            String label = same.displayName() == null || same.displayName().isBlank()
                    ? same.username() : same.displayName();
            if (phone != null && same.phone() != null && !same.phone().equals(phone)) {
                conflicts.record(provider, OrgSyncConflictService.PHONE_MISMATCH, p.id(), p.name(),
                        "现有账号「" + label + "」的手机号与通讯录不一致");
            } else {
                conflicts.record(provider, OrgSyncConflictService.SAME_NAME, p.id(), p.name(),
                        "已有同名账号「" + label + "」，请确认是否是同一个人");
            }
        }
        if (p.managerId() != null && !activePeople.contains(p.managerId())) {
            conflicts.record(provider, OrgSyncConflictService.MANAGER_MISSING, p.id(), p.name(),
                    "通讯录里没有其直接上级");
        }
        for (String dept : p.departmentIds()) {
            if (!deptIds.containsKey(dept)) {
                conflicts.record(provider, OrgSyncConflictService.DEPARTMENT_MISSING, p.id(), p.name(),
                        "部门 " + dept + " 不在通讯录的部门树里");
                break;
            }
        }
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

    private static String email(String raw) {
        return raw == null || raw.isBlank() ? null : raw.strip().toLowerCase(java.util.Locale.ROOT);
    }
}

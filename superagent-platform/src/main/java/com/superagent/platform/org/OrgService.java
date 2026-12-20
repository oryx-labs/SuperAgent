package com.superagent.platform.org;

import com.superagent.api.org.OrgDepartmentDto;
import com.superagent.api.org.OrgMemberDto;
import com.superagent.api.org.OrgOverviewDto;
import com.superagent.api.org.OrgRequests;
import com.superagent.core.error.ConflictException;
import com.superagent.core.error.NotFoundException;
import com.superagent.core.org.Department;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgDirectory;
import com.superagent.core.org.OrgStore;
import com.superagent.core.settings.SystemSettingStore;
import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.User;
import com.superagent.core.user.UserStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The company's organisation: a department tree, who sits in which department and who reports to whom.
 * Kept by hand here while the company has no automatic sync; once it is switched on ({@code org.sync.mode}
 * is {@code auto}), the directory is the source and every write is refused so the two can't drift.
 */
@Service
public class OrgService implements OrgDirectory {

    static final String SYNC_MODE = "org.sync.mode";
    static final String SYNC_LAST_AT = "org.sync.lastAt";
    private static final String SYNC_ADDED = "org.sync.added";
    private static final String SYNC_UPDATED = "org.sync.updated";
    private static final String AUTO = "auto";
    private static final Set<String> KNOWN_ROLES = Set.of("ADMIN", "USER");
    private static final int MAX_DEPTH = 16;

    private final OrgStore store;
    private final UserStore users;
    private final SystemSettingStore settings;

    private com.superagent.core.tenant.CompanyStore companies; // null in tests: no ownership rule to enforce
    private com.superagent.core.audit.AuditRecorder audit; // null in tests: nothing to record

    public OrgService(OrgStore store, UserStore users, SystemSettingStore settings) {
        this.store = store;
        this.users = users;
        this.settings = settings;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAudit(com.superagent.core.audit.AuditRecorder audit) {
        this.audit = audit;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCompanies(com.superagent.core.tenant.CompanyStore companies) {
        this.companies = companies;
    }

    private org.springframework.context.ApplicationEventPublisher events; // null in tests: nobody told

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEvents(org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
    }

    /** What permission decisions know about someone changed ({@code userId} null: many people). */
    private void subjectChanged(String userId, String what) {
        if (events != null) {
            events.publishEvent(new com.superagent.core.permission.SubjectChanged(
                    com.superagent.core.tenant.TenantContext.require(), userId, what));
        }
    }

    // ---- reading ----

    public OrgOverviewDto overview() {
        Map<String, String> config = settings.all();
        return new OrgOverviewDto(mode(config), instant(config.get(SYNC_LAST_AT)), integer(config.get(SYNC_ADDED)),
                integer(config.get(SYNC_UPDATED)), integer(config.get(OrgSuiteService.SYNC_DISABLED)),
                blankToNull(config.get(OrgSuiteService.SYNC_STATUS)), blankToNull(config.get(OrgSuiteService.SYNC_ERROR)),
                blankToNull(config.get(OrgSuiteService.PROVIDER)), "true".equals(config.get(OrgSuiteService.AUTO_SYNC)),
                integer(config.get(OrgSuiteService.SYNC_FAILURES)), instant(config.get(OrgSuiteService.SYNC_RETRY_AT)),
                tree(), members(null));
    }

    public List<OrgDepartmentDto> tree() {
        List<Department> all = store.departments();
        List<DepartmentMember> memberships = store.memberships();
        Map<String, String> names = userNames();
        Map<String, Integer> own = new HashMap<>();
        memberships.forEach(m -> own.merge(m.departmentId(), 1, Integer::sum));
        Map<String, List<Department>> children = new LinkedHashMap<>();
        all.forEach(d -> children.computeIfAbsent(d.parentId() == null ? "" : d.parentId(), k -> new ArrayList<>()).add(d));
        // A subtree's headcount: everybody in it and in the departments below it.
        Map<String, Integer> subtree = new HashMap<>();
        all.forEach(d -> subtreeSum(d, children, own, subtree, new HashSet<>()));
        List<OrgDepartmentDto> roots = new ArrayList<>();
        for (Department d : sorted(children.getOrDefault("", List.of()))) {
            roots.add(node(d, children, names, subtree, 0));
        }
        return roots;
    }

    /** Everyone, or the people in one department and the departments below it; {@code "unassigned"} for no department. */
    public List<OrgMemberDto> members(String departmentId) {
        Map<String, Department> departments = new HashMap<>();
        store.departments().forEach(d -> departments.put(d.id(), d));
        Map<String, List<DepartmentMember>> byUser = membershipsByUser();
        List<User> everyone = new ArrayList<>(users.listUsers());
        everyone.sort(Comparator.comparing(u -> label(u).toLowerCase(java.util.Locale.ROOT)));
        Set<String> inScope = null;
        if (departmentId != null && !departmentId.isBlank() && !"unassigned".equals(departmentId)) {
            if (!departments.containsKey(departmentId)) {
                throw new NotFoundException("Department not found: " + departmentId);
            }
            inScope = subtreeIds(departmentId, departments);
        }
        final Set<String> scope = inScope;
        List<OrgMemberDto> out = new ArrayList<>();
        for (User u : everyone) {
            List<DepartmentMember> rows = byUser.getOrDefault(u.id(), List.of());
            if ("unassigned".equals(departmentId) && !rows.isEmpty()) {
                continue;
            }
            if (scope != null && rows.stream().noneMatch(m -> scope.contains(m.departmentId()))) {
                continue;
            }
            List<OrgMemberDto.Department> depts = new ArrayList<>();
            for (DepartmentMember m : rows) {
                Department d = departments.get(m.departmentId());
                if (d != null) {
                    depts.add(new OrgMemberDto.Department(d.id(), d.name(), m.primary()));
                }
            }
            // Primary first, so the table can show it bold and count the rest as "+n".
            depts.sort(Comparator.comparing(OrgMemberDto.Department::primary).reversed()
                    .thenComparing(OrgMemberDto.Department::name));
            String title = rows.stream().map(DepartmentMember::title).filter(Objects::nonNull).findFirst().orElse(null);
            out.add(new OrgMemberDto(u.id(), u.username(), label(u), title, u.managerUserId(),
                    List.copyOf(u.roles()), u.enabled(), u.leftAt(), depts));
        }
        return out;
    }

    @Override
    public Map<String, String> managers() {
        Map<String, String> out = new HashMap<>();
        users.listUsers().stream().filter(u -> u.managerUserId() != null && !u.managerUserId().isBlank())
                .forEach(u -> out.put(u.id(), u.managerUserId()));
        return out;
    }

    @Override
    public List<String> departmentPaths(String userId) {
        Map<String, Department> departments = new HashMap<>();
        store.departments().forEach(d -> departments.put(d.id(), d));
        Set<String> paths = new LinkedHashSet<>();
        for (DepartmentMember m : membershipsByUser().getOrDefault(userId, List.of())) {
            String path = pathOf(m.departmentId(), departments);
            if (path != null) {
                paths.add(path);
            }
        }
        return List.copyOf(paths);
    }

    // ---- departments ----

    public OrgDepartmentDto createDepartment(OrgRequests.SaveDepartment request) {
        requireWritable();
        String name = name(request.name());
        requireParentExists(request.parentId());
        int sort = request.sortOrder() != null ? request.sortOrder() : nextSort(request.parentId());
        String manager = manager(request.managerUserId());
        Department d = store.saveDepartment(Department.manual(UUID.randomUUID().toString(), name,
                blankToNull(request.parentId()), sort, manager, Instant.now()));
        return new OrgDepartmentDto(d.id(), d.name(), d.parentId(), d.sortOrder(), d.managerUserId(),
                userIdName(manager), d.provider(), d.externalId(), 0, List.of());
    }

    public OrgDepartmentDto updateDepartment(String id, OrgRequests.SaveDepartment request) {
        requireWritable();
        Department existing = store.department(id)
                .orElseThrow(() -> new NotFoundException("Department not found: " + id));
        String parentId = existing.parentId();
        if (request.parentId() != null) {
            parentId = blankToNull(request.parentId());
            requireParentExists(parentId);
            if (Objects.equals(parentId, id) || subtreeIds(id).contains(parentId)) {
                throw new ConflictException("A department cannot be moved under itself");
            }
        }
        Department updated = new Department(existing.id(), existing.provider(), existing.externalId(),
                request.name() == null ? existing.name() : name(request.name()), parentId,
                request.sortOrder() == null ? existing.sortOrder() : request.sortOrder(),
                request.managerUserId() == null ? existing.managerUserId() : manager(request.managerUserId()),
                existing.createdAt(), Instant.now());
        store.saveDepartment(updated);
        return new OrgDepartmentDto(updated.id(), updated.name(), updated.parentId(), updated.sortOrder(),
                updated.managerUserId(), userIdName(updated.managerUserId()), updated.provider(), updated.externalId(),
                0, List.of());
    }

    public void deleteDepartment(String id) {
        requireWritable();
        store.department(id).orElseThrow(() -> new NotFoundException("Department not found: " + id));
        boolean hasChildren = store.departments().stream().anyMatch(d -> Objects.equals(d.parentId(), id));
        if (hasChildren) {
            throw new ConflictException("Department has sub-departments; move or delete them first");
        }
        if (store.hasMembers(id)) {
            throw new ConflictException("Department still has members; move them first");
        }
        store.deleteDepartment(id);
    }

    // ---- members ----

    /** Replaces a person's placement: departments (one primary), title, manager and roles. */
    public OrgMemberDto updateMember(String userId, OrgRequests.SaveMember request) {
        return updateMember(userId, request, null);
    }

    /** {@code actor}: who is doing it; only the owner may change another administrator's placement or roles. */
    public OrgMemberDto updateMember(String userId, OrgRequests.SaveMember request, String actor) {
        requireWritable();
        User user = users.findById(userId).orElseThrow(() -> new NotFoundException("User not found: " + userId));
        Set<String> nextRoles = request.roles() != null ? new LinkedHashSet<>(request.roles()) : user.roles();
        requireCanManage(actor, user, nextRoles);
        Map<String, Department> departments = new HashMap<>();
        store.departments().forEach(d -> departments.put(d.id(), d));

        List<DepartmentMember> current = membershipsByUser().getOrDefault(userId, List.of());
        String currentTitle = current.stream().map(DepartmentMember::title).filter(Objects::nonNull).findFirst().orElse(null);
        List<String> deptIds;
        if (request.departmentIds() == null) {
            deptIds = current.stream().map(DepartmentMember::departmentId).distinct().toList();
        } else {
            deptIds = request.departmentIds().stream().filter(v -> v != null && !v.isBlank()).distinct().toList();
        }
        for (String deptId : deptIds) {
            if (!departments.containsKey(deptId)) {
                throw new NotFoundException("Department not found: " + deptId);
            }
        }
        String primary = request.primaryDepartmentId();
        if (primary == null) {
            primary = current.stream().filter(DepartmentMember::primary).map(DepartmentMember::departmentId)
                    .filter(deptIds::contains).findFirst().orElse(deptIds.isEmpty() ? null : deptIds.get(0));
        }
        if (primary != null && !deptIds.contains(primary)) {
            throw new IllegalArgumentException("The primary department must be one of the person's departments");
        }
        String title = request.title() == null ? currentTitle : blankToNull(request.title());
        List<DepartmentMember> rows = new ArrayList<>();
        for (String deptId : deptIds) {
            rows.add(new DepartmentMember(userId, deptId, deptId.equals(primary), title));
        }

        User updated = user;
        if (request.managerUserId() != null) {
            String manager = manager(request.managerUserId());
            if (userId.equals(manager)) {
                throw new IllegalArgumentException("A person cannot be their own manager");
            }
            updated = updated.withManager(manager);
        }
        if (request.roles() != null) {
            Set<String> roles = new LinkedHashSet<>(request.roles());
            if (!KNOWN_ROLES.containsAll(roles)) {
                throw new IllegalArgumentException("Unknown role: " + roles);
            }
            if (roles.isEmpty()) {
                roles.add("USER");
            }
            if (!roles.equals(updated.roles())) {
                requireOwnerKeepsAdmin(updated, roles);
                requireAnAdminLeft(updated, roles);
                auditRoles(actor, updated, roles);
                updated = updated.withRoles(roles);
            }
        }
        users.save(updated);
        store.setMemberships(userId, rows);
        subjectChanged(userId, "org");
        return member(userId);
    }

    /** Adds the person to a department without touching their other ones (dragged onto the tree). */
    public OrgMemberDto addToDepartment(String userId, String departmentId) {
        requireWritable();
        users.findById(userId).orElseThrow(() -> new NotFoundException("User not found: " + userId));
        store.department(departmentId).orElseThrow(() -> new NotFoundException("Department not found: " + departmentId));
        List<DepartmentMember> rows = new ArrayList<>(membershipsByUser().getOrDefault(userId, List.of()));
        if (rows.stream().noneMatch(m -> m.departmentId().equals(departmentId))) {
            boolean hasPrimary = rows.stream().anyMatch(DepartmentMember::primary);
            String title = rows.stream().map(DepartmentMember::title).filter(Objects::nonNull).findFirst().orElse(null);
            rows.add(new DepartmentMember(userId, departmentId, !hasPrimary, title));
            store.setMemberships(userId, rows);
            subjectChanged(userId, "org");
        }
        return member(userId);
    }

    // ---- internals ----

    private OrgMemberDto member(String userId) {
        return members(null).stream().filter(m -> m.userId().equals(userId)).findFirst()
                .orElseThrow(() -> new NotFoundException("User not found: " + userId));
    }

    private Map<String, List<DepartmentMember>> membershipsByUser() {
        Map<String, List<DepartmentMember>> out = new HashMap<>();
        for (DepartmentMember m : store.memberships()) {
            out.computeIfAbsent(m.userId(), k -> new ArrayList<>()).add(m);
        }
        return out;
    }

    private Map<String, String> userNames() {
        Map<String, String> out = new HashMap<>();
        users.listUsers().forEach(u -> out.put(u.id(), label(u)));
        return out;
    }

    private String userIdName(String userId) {
        if (userId == null) {
            return null;
        }
        return users.findById(userId).map(OrgService::label).orElse(null);
    }

    private static String label(User u) {
        return u.displayName() == null || u.displayName().isBlank() ? u.username() : u.displayName();
    }

    private OrgDepartmentDto node(Department d, Map<String, List<Department>> children, Map<String, String> names,
                                  Map<String, Integer> subtree, int depth) {
        List<OrgDepartmentDto> kids = new ArrayList<>();
        if (depth < MAX_DEPTH) {
            for (Department child : sorted(children.getOrDefault(d.id(), List.of()))) {
                kids.add(node(child, children, names, subtree, depth + 1));
            }
        }
        return new OrgDepartmentDto(d.id(), d.name(), d.parentId(), d.sortOrder(), d.managerUserId(),
                d.managerUserId() == null ? null : names.get(d.managerUserId()), d.provider(), d.externalId(),
                subtree.getOrDefault(d.id(), 0), kids);
    }

    private static int subtreeSum(Department d, Map<String, List<Department>> children, Map<String, Integer> own,
                                  Map<String, Integer> out, Set<String> stack) {
        if (!stack.add(d.id())) {
            return 0; // a cycle the data shouldn't have; don't hang on it
        }
        int total = own.getOrDefault(d.id(), 0);
        for (Department child : children.getOrDefault(d.id(), List.of())) {
            total += subtreeSum(child, children, own, out, stack);
        }
        stack.remove(d.id());
        out.put(d.id(), total);
        return total;
    }

    private Set<String> subtreeIds(String rootId) {
        Map<String, Department> departments = new HashMap<>();
        store.departments().forEach(d -> departments.put(d.id(), d));
        return subtreeIds(rootId, departments);
    }

    private static Set<String> subtreeIds(String rootId, Map<String, Department> departments) {
        Set<String> ids = new LinkedHashSet<>();
        collect(rootId, departments, ids, 0);
        return ids;
    }

    private static void collect(String id, Map<String, Department> departments, Set<String> out, int depth) {
        if (depth > MAX_DEPTH || !out.add(id)) {
            return;
        }
        departments.values().stream().filter(d -> id.equals(d.parentId()))
                .forEach(d -> collect(d.id(), departments, out, depth + 1));
    }

    private static String pathOf(String departmentId, Map<String, Department> departments) {
        List<String> names = new ArrayList<>();
        String id = departmentId;
        for (int i = 0; i < MAX_DEPTH && id != null; i++) {
            Department d = departments.get(id);
            if (d == null) {
                return null;
            }
            names.add(0, d.name());
            id = d.parentId();
        }
        return names.isEmpty() ? null : String.join("/", names);
    }

    private int nextSort(String parentId) {
        return store.departments().stream()
                .filter(d -> Objects.equals(d.parentId(), blankToNull(parentId)))
                .mapToInt(Department::sortOrder).max().orElse(0) + 10;
    }

    private static List<Department> sorted(List<Department> departments) {
        return departments.stream()
                .sorted(Comparator.comparingInt(Department::sortOrder).thenComparing(Department::name))
                .toList();
    }

    private void requireWritable() {
        if (AUTO.equals(mode(settings.all()))) {
            throw new ConflictException("The organisation is synced automatically; it is read-only here");
        }
    }

    private void requireParentExists(String parentId) {
        if (blankToNull(parentId) != null && store.department(parentId).isEmpty()) {
            throw new NotFoundException("Parent department not found: " + parentId);
        }
    }

    private void requireAnAdminLeft(User user, Set<String> newRoles) {
        boolean wasAdmin = isAdminOrOwner(user);
        boolean stillAdmin = newRoles.contains("ADMIN") || isOwner(user.id());
        if (wasAdmin && !stillAdmin && users.listUsers().stream()
                .noneMatch(u -> !u.id().equals(user.id()) && isAdminOrOwner(u))) {
            throw new ConflictException("The company needs at least one administrator");
        }
    }

    /** Administrators by role, and the company's owner whatever their stored roles say. */
    private boolean isAdminOrOwner(User user) {
        return user.isAdmin() || isOwner(user.id());
    }

    private void auditRoles(String actor, User before, Set<String> nextRoles) {
        if (audit == null || actor == null) {
            return;
        }
        audit.record(actor, "user.roles", "user", before.id(), label(before),
                "roles " + before.roles() + " → " + nextRoles);
    }

    /** The owner is a company attribute: no role edit can take its administrator rights away; only transfer does. */
    private void requireOwnerKeepsAdmin(User user, Set<String> newRoles) {
        if (newRoles.contains("ADMIN") || !isOwner(user.id())) {
            return;
        }
        throw new ConflictException("公司所有者不能取消管理员角色，请先转让所有权");
    }

    /** Only the owner grants or takes away ADMIN; an administrator may edit members, not other administrators. */
    private void requireCanManage(String actor, User target, Set<String> nextRoles) {
        if (companies == null || actor == null || isOwner(actor)) {
            return;
        }
        String owner = TenantContext.current().flatMap(companies::find)
                .map(c -> c.ownerUserId()).orElse(null);
        if (owner != null && owner.equals(target.id())) {
            throw new ConflictException("只有公司所有者可以修改公司所有者");
        }
        if (target.isAdmin() && !target.id().equals(actor)) {
            throw new ConflictException("只有公司所有者可以修改其他管理员");
        }
        boolean granting = nextRoles != null && nextRoles.contains("ADMIN") && !target.isAdmin();
        boolean revoking = target.isAdmin() && (nextRoles == null || !nextRoles.contains("ADMIN"));
        if (granting || revoking) {
            throw new ConflictException("只有公司所有者可以授予或撤销管理员");
        }
    }

    private boolean isOwner(String userId) {
        return companies != null && TenantContext.current().flatMap(companies::find)
                .map(c -> userId.equals(c.ownerUserId())).orElse(false);
    }

    private String manager(String managerUserId) {
        String id = blankToNull(managerUserId);
        if (id != null && users.findById(id).isEmpty()) {
            throw new NotFoundException("Manager not found: " + id);
        }
        return id;
    }

    private static String name(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("A department needs a name");
        }
        if (value.length() > 120) {
            throw new IllegalArgumentException("Department name is too long");
        }
        return value;
    }

    private static String mode(Map<String, String> config) {
        return AUTO.equals(config.get(SYNC_MODE)) ? AUTO : "manual";
    }

    private static Instant instant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Integer integer(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}

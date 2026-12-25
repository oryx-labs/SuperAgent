package com.superagent.cost.usage;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.superagent.api.usage.UsageDtos;
import com.superagent.core.agent.Agent;
import com.superagent.core.agent.AgentStatus;
import com.superagent.core.agent.AgentStore;
import com.superagent.core.gateway.GatewayReportMode;
import com.superagent.core.gateway.GatewayReportPolicy;
import com.superagent.core.org.DepartmentMember;
import com.superagent.core.org.OrgStore;
import com.superagent.core.usage.TokenUsage;
import com.superagent.core.usage.UsageAggregateQuery;
import com.superagent.core.usage.UsageBucket;
import com.superagent.core.usage.UsageContext;
import com.superagent.core.usage.UsageGroup;
import com.superagent.core.usage.UsageRecord;
import com.superagent.core.usage.UsageRecorder;
import com.superagent.core.usage.UsageRows;
import com.superagent.core.usage.UsageStore;
import com.superagent.core.user.UserStore;
import com.superagent.cost.ModelPriceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Every model run's tokens, on the person it was for, and what they come to. Tokens are the raw cost and are kept
 * exactly as the CLI counted them; the dollar figure is an estimate from list prices at the time (prices move, relays
 * bill differently), kept with each record so past totals don't shift.
 */
@Service
public class TokenUsageService implements UsageRecorder, com.superagent.core.usage.UsageSpend {

    private static final Logger log = LoggerFactory.getLogger(TokenUsageService.class);
    /** Without a listed cache price: what the main vendors charge relative to input (reads ~10%, writes 1.25×, 1h 2×). */
    private static final double CACHE_READ = 0.1;
    /** The background's own checks are booked to this "user" (see ProviderInferenceProbe). */
    private static final String SYSTEM = com.superagent.platform.provider.ProviderInferenceProbe.SYSTEM_USER;
    private static final double CACHE_WRITE = 1.25;
    private static final double CACHE_WRITE_1H = 2.0;

    private final UsageStore store;
    private final ModelPriceService prices;
    private com.superagent.core.observability.SpanRecorder observability; // null in tests: nothing is recorded
    private final AgentStore agents;
    private final UserStore users;
    private final ObjectMapper json = new ObjectMapper()
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final com.superagent.core.task.TaskStore tasks;
    private com.superagent.core.task.TaskLinkStore links; // null in tests: no subtasks
    private GatewayReportPolicy reportPolicy; // null in tests / no gateway: LEGACY
    private com.superagent.core.project.ProjectAccess projects; // null in tests: no project on the records
    private com.superagent.core.project.ProjectStore projectStore; // null in tests: projects show by id
    private com.superagent.platform.quota.UserQuotaService userQuotas; // null in tests: no personal limits

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setUserQuotas(com.superagent.platform.quota.UserQuotaService userQuotas) {
        this.userQuotas = userQuotas;
    }
    private com.superagent.platform.provider.ProviderService providers; // null in tests: no model status to keep

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProviders(com.superagent.platform.provider.ProviderService providers) {
        this.providers = providers;
    }

    private com.superagent.core.org.OrgStore org; // null in tests: no departments

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOrg(com.superagent.core.org.OrgStore org) {
        this.org = org;
    }

    private com.superagent.platform.settings.SettingsService settings; // null in tests: amounts stay in USD

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSettings(com.superagent.platform.settings.SettingsService settings) {
        this.settings = settings;
    }

    /** The company's currency for showing money, and how many of it one USD is. */
    record Display(String currency, double rate) {
        static final Display USD = new Display(com.superagent.platform.settings.SettingsService.USD, 1);

        Double amount(Double usd) {
            return usd == null ? null : usd * rate;
        }

        UsageDtos.Total total(UsageDtos.Total t) {
            return t == null ? null : t.withDisplay(currency, amount(t.costUsd()));
        }

        List<UsageDtos.Total> totals(List<UsageDtos.Total> list) {
            return list == null ? null : list.stream().map(this::total).toList();
        }
    }

    /** Amounts are only shown in another currency, never kept in one: a setting that can't be read leaves them in USD. */
    Display display() {
        if (settings == null) {
            return Display.USD;
        }
        try {
            if (!com.superagent.platform.settings.SettingsService.CNY.equals(settings.displayCurrency())) {
                return Display.USD;
            }
            return new Display(com.superagent.platform.settings.SettingsService.CNY, settings.cnyExchangeRate().doubleValue());
        } catch (RuntimeException e) {
            log.warn("Could not read the usage display currency, showing USD: {}", e.toString());
            return Display.USD;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLinks(com.superagent.core.task.TaskLinkStore links) {
        this.links = links;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setGatewayReport(ObjectProvider<GatewayReportPolicy> policy) {
        this.reportPolicy = policy == null ? null : policy.getIfAvailable();
    }

    /** Tests wire report mode without Spring. */
    void setGatewayReportForTest(GatewayReportPolicy policy) {
        this.reportPolicy = policy;
    }

    private ObjectProvider<com.superagent.core.usage.OwnAccountBilling> ownAccounts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOwnAccountBilling(ObjectProvider<com.superagent.core.usage.OwnAccountBilling> ownAccounts) {
        this.ownAccounts = ownAccounts;
    }

    /** No company setting to ask (a test, a deployment without employees' computers): the default, the company's. */
    private boolean companyPaysOwnAccounts() {
        com.superagent.core.usage.OwnAccountBilling b = ownAccounts == null ? null : ownAccounts.getIfAvailable();
        return b == null || b.companyPays();
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProjectStore(com.superagent.core.project.ProjectStore projectStore) {
        this.projectStore = projectStore;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProjects(com.superagent.core.project.ProjectAccess projects) {
        this.projects = projects;
    }

    /**
     * Project at record time: task's project first, else the agent's.
     * Lookup failures must not drop the usage row (projects may live on PostgreSQL while usage is on ClickHouse);
     * missing {@link com.superagent.core.tenant.TenantContext} still fails fast.
     */
    private String projectOf(UsageContext context) {
        if (projects == null || context == null) {
            return null;
        }
        try {
            if (context.taskId() != null) {
                var fromTask = projects.projectOfTask(context.taskId());
                if (fromTask.isPresent()) {
                    return fromTask.get();
                }
            }
            if (context.agentId() != null) {
                return projects.projectOfAgent(context.agentId()).orElse(null);
            }
            return null;
        } catch (IllegalStateException e) {
            throw e; // no company context, etc. — do not record under the wrong tenant
        } catch (RuntimeException e) {
            log.warn("project lookup failed while recording {} usage; saving without projectId: {}",
                    context.source(), e.toString());
            return null;
        }
    }

    /** The task a run counts toward: a subtask's runs count toward its complex task. */
    private java.util.function.UnaryOperator<String> rootTask() {
        if (links == null) {
            return id -> id;
        }
        Map<String, String> parent = new java.util.HashMap<>();
        links.all().stream().filter(l -> l.parentId() != null).forEach(l -> parent.put(l.taskId(), l.parentId()));
        return id -> id == null ? null : parent.getOrDefault(id, id);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setObservability(com.superagent.core.observability.SpanRecorder observability) {
        this.observability = observability;
    }

    public TokenUsageService(UsageStore store, ModelPriceService prices, AgentStore agents, UserStore users,
                             com.superagent.core.task.TaskStore tasks) {
        this.store = store;
        this.prices = prices;
        this.agents = agents;
        this.users = users;
        this.tasks = tasks;
    }

    // --- recording ---

    @Override
    public Double record(UsageContext context, String tokensJson) {
        return record(context, tokensJson, com.superagent.core.usage.RunMeter.Stats.NONE);
    }

    @Override
    public Double record(UsageContext context, String tokensJson, com.superagent.core.usage.RunMeter.Stats stats) {
        List<TokenUsage> used;
        try {
            used = List.of(json.readValue(tokensJson, TokenUsage[].class));
        } catch (Exception e) {
            log.warn("unreadable token usage from a {} run: {}", context.source(), tokensJson);
            return null;
        }
        Instant now = Instant.now();
        Double total = null;
        String project = projectOf(context);
        // On a computer's own sign-in: the company's spend unless it said otherwise, then priced like any other run.
        boolean theirs = context.localAccount() && !companyPaysOwnAccounts();
        boolean first = true;
        for (TokenUsage u : used) {
            if (u.nothingUsed()) {
                continue;
            }
            // On an employee's own account their plan prices it (Qoder in its own credits): tokens only, no estimate.
            Double usd = theirs ? null : u.credits() != null ? creditCost(u.credits()) : cost(u);
            recordModelCall(context, u, usd, now);
            // The run's tools and time go on its first model only, so adding records up counts them once.
            store.save(new UsageRecord(UUID.randomUUID().toString(), now, context.user(), context.source(),
                    context.agentId(), context.taskId(), context.sessionId(), context.cli(), u.model(), u.input(),
                    u.cacheRead(), u.cacheWrite(), u.cacheWrite1h(), u.output(), u.reasoning(), u.contextTokens(), usd,
                    theirs ? null : u.cliCostUsd(), context.messageId(), project, context.step(), u.requests(),
                    first ? stats.toolCalls() : 0, first ? stats.durationMs() : 0, stats.outcome(), context.runId(),
                    theirs ? UsageRecord.LOCAL : usd == null ? UsageRecord.UNPRICED : null, u.credits()));
            first = false;
            if (usd != null) {
                total = (total == null ? 0 : total) + usd;
            }
            // A real run's answer is the model check, for free (the background's own checks record their result).
            if (providers != null && !SYSTEM.equals(context.user())) {
                providers.answered(context.cli(), u.model());
            }
        }
        if (userQuotas != null && context.user() != null && !SYSTEM.equals(context.user())) {
            try {
                userQuotas.afterUsage(context.user()); // their spend moved: tell them when a level is crossed
            } catch (RuntimeException e) {
                log.warn("could not update {}'s quota after a run: {}", context.user(), e.getMessage());
            }
        }
        return total;
    }

    /** One ledger row per model call, so the cost page does not have to re-derive it from the old usage table. */
    private void recordModelCall(UsageContext context, TokenUsage u, Double usd, Instant now) {
        if (observability == null) {
            return;
        }
        String traceId = context.taskId() != null && !context.taskId().isBlank() ? "task:" + context.taskId()
                : context.sessionId() != null && !context.sessionId().isBlank()
                    ? "turn:" + context.sessionId() + ":" + (context.messageId() == null
                        ? String.valueOf(now.toEpochMilli()) : context.messageId())
                    : "run:" + (context.runId() == null ? String.valueOf(now.toEpochMilli()) : context.runId());
        java.util.Map<String, Object> snapshot = new java.util.LinkedHashMap<>();
        if (u.model() != null) {
            prices.price(u.model()).ifPresent(p -> {
                snapshot.put("input", p.input());
                snapshot.put("output", p.output());
                if (p.cacheRead() != null) {
                    snapshot.put("cacheRead", p.cacheRead());
                }
                if (p.cacheWrite() != null) {
                    snapshot.put("cacheWrite", p.cacheWrite());
                }
                if (p.source() != null) {
                    snapshot.put("source", p.source());
                }
            });
        }
        observability.modelCall(new com.superagent.core.observability.ObsModelCall(
                UUID.randomUUID().toString(), traceId, null, u.model(), context.cli(), snapshot, u.input(), u.output(),
                u.cacheRead(), u.cacheWrite(), usd == null ? 0 : usd, null, null,
                com.superagent.core.observability.ObsStatus.OK, null, now));
    }

    @Override
    public void recordMissing(UsageContext context, String model, com.superagent.core.usage.RunMeter.Stats stats) {
        boolean theirs = context.localAccount() && !companyPaysOwnAccounts();
        store.save(new UsageRecord(UUID.randomUUID().toString(), Instant.now(), context.user(), context.source(),
                context.agentId(), context.taskId(), context.sessionId(), context.cli(), model, 0, 0, 0, 0, 0, 0, 0,
                null, null, context.messageId(), projectOf(context), context.step(), 0, stats.toolCalls(),
                stats.durationMs(), "usage_missing", context.runId(), theirs ? UsageRecord.LOCAL : null));
    }

    @Override
    public void recordCost(UsageContext context, String model, double usd) {
        store.save(new UsageRecord(UUID.randomUUID().toString(), Instant.now(), context.user(), context.source(),
                context.agentId(), context.taskId(), context.sessionId(), context.cli(), model, 0, 0, 0, 0, 0, 0, 0, usd,
                null, null, projectOf(context), null, 0, 0, 0, null, context.runId()));
    }

    /** USD for credits at the company's Qoder credit price (kept in CNY); null until one is set. */
    Double creditCost(double credits) {
        if (settings == null) {
            return null;
        }
        return settings.qoderCreditPriceCny()
                .map(cny -> credits * cny.doubleValue() / settings.cnyExchangeRate().doubleValue()).orElse(null);
    }

    /** USD by list price; null when the model has none. */
    Double cost(TokenUsage u) {
        Optional<ModelPriceService.Price> found = prices.price(u.model());
        if (found.isEmpty()) {
            return null;
        }
        ModelPriceService.Price p = found.get();
        double read = p.cacheRead() != null ? p.cacheRead() : p.input() * CACHE_READ;
        double write = p.cacheWrite() != null ? p.cacheWrite() : p.input() * CACHE_WRITE;
        long hour = Math.min(u.cacheWrite1h(), u.cacheWrite());
        double usd = u.input() * p.input() + u.cacheRead() * read + (u.cacheWrite() - hour) * write
                + hour * p.input() * CACHE_WRITE_1H + u.output() * p.output();
        return usd / 1_000_000;
    }

    // --- reading ---

    /** What each of these replies of {@code agentId}'s chat cost; replies with no record are left out. */
    public List<UsageDtos.Turn> forReplies(String agentId, java.util.Collection<String> messageIds) {
        Map<String, List<UsageRecord>> byMessage = new java.util.LinkedHashMap<>();
        reportRows(activeReportMode(), store.forMessages(messageIds)).stream().filter(r -> agentId.equals(r.agentId()))
                .forEach(r -> byMessage.computeIfAbsent(r.messageId(), k -> new ArrayList<>()).add(r));
        List<UsageDtos.Turn> out = new ArrayList<>();
        Display display = byMessage.isEmpty() ? Display.USD : display();
        byMessage.forEach((id, rows) -> {
            boolean partial = rows.stream().anyMatch(r -> r.costUsd() == null && (r.total() > 0 || "usage_missing".equals(r.outcome())));
            Double usd = rows.stream().allMatch(r -> r.costUsd() == null) ? null
                    : rows.stream().map(UsageRecord::costUsd).filter(java.util.Objects::nonNull).mapToDouble(Double::doubleValue).sum();
            out.add(new UsageDtos.Turn(id, usd, partial, rows.stream().mapToLong(UsageRecord::total).sum(),
                    rows.stream().mapToLong(UsageRecord::contextTokens).max().orElse(0),
                    rows.stream().mapToInt(UsageRecord::requests).sum(), rows.stream().mapToInt(UsageRecord::toolCalls).sum(),
                    rows.stream().mapToLong(UsageRecord::durationMs).sum(), rows.get(rows.size() - 1).outcome(),
                    rows.stream().map(UsageRecord::model).filter(java.util.Objects::nonNull).distinct().toList(),
                    parts(rows), display.currency(), display.amount(usd)));
        });
        return out;
    }

    /** The rows' tokens and, where every row is priced, their cost, by kind of token. */
    UsageDtos.Parts parts(List<UsageRecord> rows) {
        long in = 0, write = 0, read = 0, outTokens = 0;
        double[] usd = new double[4];
        boolean priced = true;
        for (UsageRecord r : rows) {
            in += r.input();
            write += r.cacheWrite();
            read += r.cacheRead();
            outTokens += r.output(); // as cost() bills it
            Optional<ModelPriceService.Price> found = r.model() == null ? Optional.empty() : prices.price(r.model());
            if (found.isEmpty()) {
                priced = false;
                continue;
            }
            ModelPriceService.Price p = found.get();
            double readPrice = p.cacheRead() != null ? p.cacheRead() : p.input() * CACHE_READ;
            double writePrice = p.cacheWrite() != null ? p.cacheWrite() : p.input() * CACHE_WRITE;
            long hour = Math.min(r.cacheWrite1h(), r.cacheWrite());
            usd[0] += r.input() * p.input() / 1_000_000;
            usd[1] += ((r.cacheWrite() - hour) * writePrice + hour * p.input() * CACHE_WRITE_1H) / 1_000_000;
            usd[2] += r.cacheRead() * readPrice / 1_000_000;
            usd[3] += r.output() * p.output() / 1_000_000;
        }
        return priced ? new UsageDtos.Parts(in, write, read, outTokens, usd[0], usd[1], usd[2], usd[3])
                : new UsageDtos.Parts(in, write, read, outTokens, null, null, null, null);
    }

    public UsageDtos.Task forTask(String taskId) {
        // A complex task's cost is its own runs plus every subtask's.
        List<String> kids = links == null ? List.of() : links.children(taskId);
        List<UsageRecord> all = new java.util.ArrayList<>(store.forTask(taskId));
        kids.forEach(k -> all.addAll(store.forTask(k)));
        List<UsageRecord> records = new java.util.ArrayList<>(reportRows(activeReportMode(), all));
        // A historical unpriced alias can be shown using a reference price without changing stored spend or quotas.
        records.replaceAll(this::withReferenceEstimate);
        records.sort(Comparator.comparing(UsageRecord::at));
        records = byTurn(records);
        Map<String, String> agentNames = agentNames();
        List<UsageDtos.Total> byTask = kids.isEmpty() ? List.of() : group(records, UsageRecord::taskId,
                id -> id.equals(taskId) ? "" : tasks.findTask(id).map(com.superagent.core.task.Task::title).orElse(id));
        List<UsageDtos.Total> byStep = records.stream().allMatch(r -> r.step() == null) ? List.of()
                : group(records, r -> r.step() == null ? "" : r.step(), s -> s);
        Display d = display();
        return new UsageDtos.Task(records.stream().map(r -> row(r, agentNames)).toList(),
                d.totals(group(records, UsageRecord::model, m -> m)), d.total(total(records)), d.totals(byTask),
                d.totals(byStep), d.currency(), d.rate());
    }

    /**
     * One row per turn: a CLI that reports usage per model call (Qwen over ACP) leaves a row for every request of the
     * turn, each carrying the turn's running tool count and duration. Rows of one turn share its message id, source and
     * model; they are added up into one, and the step loses the " · model" suffix a cheaper model's turn is labelled
     * with (the model is its own column). Rows without a message id stay as they are.
     */
    static List<UsageRecord> byTurn(List<UsageRecord> records) {
        Map<String, List<UsageRecord>> turns = new LinkedHashMap<>();
        List<Object> order = new ArrayList<>();
        for (UsageRecord r : records) {
            if (r.messageId() == null || r.messageId().isBlank()) {
                order.add(r);
                continue;
            }
            String key = r.messageId() + "\n" + r.source() + "\n" + r.model();
            List<UsageRecord> turn = turns.get(key);
            if (turn == null) {
                turns.put(key, turn = new ArrayList<>());
                order.add(turn);
            }
            turn.add(r);
        }
        List<UsageRecord> out = new ArrayList<>();
        for (Object o : order) {
            if (o instanceof UsageRecord r) {
                out.add(withStep(r, baseStep(r.step())));
            } else {
                @SuppressWarnings("unchecked")
                List<UsageRecord> rows = (List<UsageRecord>) o;
                out.add(rows.size() == 1 ? withStep(rows.get(0), baseStep(rows.get(0).step())) : merge(rows));
            }
        }
        return out;
    }

    private static String baseStep(String step) {
        if (step == null) {
            return null;
        }
        int at = step.indexOf(" · ");
        return at < 0 ? step : step.substring(0, at);
    }

    private static UsageRecord withStep(UsageRecord r, String step) {
        return java.util.Objects.equals(step, r.step()) ? r : new UsageRecord(r.id(), r.at(), r.user(), r.source(),
                r.agentId(), r.taskId(), r.sessionId(), r.cli(), r.model(), r.input(), r.cacheRead(), r.cacheWrite(),
                r.cacheWrite1h(), r.output(), r.reasoning(), r.contextTokens(), r.costUsd(), r.cliCostUsd(), r.messageId(),
                r.projectId(), step, r.requests(), r.toolCalls(), r.durationMs(), r.outcome(), r.runId(), r.account(),
                r.credits());
    }

    private static UsageRecord merge(List<UsageRecord> rows) {
        UsageRecord first = rows.get(0);
        UsageRecord last = rows.get(rows.size() - 1);
        long in = 0, read = 0, write = 0, write1h = 0, out = 0, reasoning = 0, context = 0, duration = 0;
        int requests = 0, tools = 0;
        Double usd = null, cli = null, credits = null;
        String account = null;
        for (UsageRecord r : rows) {
            in += r.input();
            read += r.cacheRead();
            write += r.cacheWrite();
            write1h += r.cacheWrite1h();
            out += r.output();
            reasoning += r.reasoning();
            context = Math.max(context, r.contextTokens());
            // A row per model call reports no request count of its own: it is one request.
            requests += r.requests() > 0 ? r.requests() : r.total() > 0 ? 1 : 0;
            // Tools and time are the turn's running totals on each row (or on its first row only): the largest is the turn's.
            tools = Math.max(tools, r.toolCalls());
            duration = Math.max(duration, r.durationMs());
            usd = add(usd, r.costUsd());
            cli = add(cli, r.cliCostUsd());
            credits = add(credits, r.credits());
            account = account != null ? account : r.account();
        }
        return new UsageRecord(first.id(), first.at(), first.user(), first.source(), first.agentId(), first.taskId(),
                first.sessionId(), first.cli(), first.model(), in, read, write, write1h, out, reasoning, context, usd, cli,
                first.messageId(), first.projectId(), baseStep(first.step()), requests, tools, duration, last.outcome(),
                first.runId(), account, credits);
    }

    /** A sum that stays null while nothing in it is known. */
    private static Double add(Double sum, Double value) {
        if (value == null) {
            return sum;
        }
        return sum == null ? value : Double.valueOf(sum + value);
    }

    private UsageRecord withReferenceEstimate(UsageRecord r) {
        if (r.costUsd() != null || r.localAccount() || r.model() == null || r.total() == 0) return r;
        Optional<ModelPriceService.Price> price = prices.price(r.model());
        if (price.isEmpty() || price.get().source() == null || !price.get().source().startsWith("reference:")) return r;
        TokenUsage tokens = new TokenUsage(r.model(), r.input(), r.cacheRead(), r.cacheWrite(), r.cacheWrite1h(),
                r.output(), r.reasoning(), null, r.contextTokens(), r.requests());
        Double estimate = cost(tokens);
        if (estimate == null) return r;
        return new UsageRecord(r.id(), r.at(), r.user(), r.source(), r.agentId(), r.taskId(), r.sessionId(), r.cli(),
                r.model(), r.input(), r.cacheRead(), r.cacheWrite(), r.cacheWrite1h(), r.output(), r.reasoning(),
                r.contextTokens(), estimate, r.cliCostUsd(), r.messageId(), r.projectId(), r.step(), r.requests(),
                r.toolCalls(), r.durationMs(), r.outcome(), r.runId(), r.account());
    }

    /**
     * Every record from {@code from} to {@code to} as CSV (UTF-8 with a BOM, so spreadsheets read the Chinese):
     * {@code user}'s own, or everyone's (null). For checking against a provider's bill.
     */
    public String exportCsv(String user, Instant from, Instant to, ZoneId zone) {
        return csvBody(loadForReport(activeReportMode(), user, from, to), zone);
    }

    private String csvBody(List<UsageRecord> source, ZoneId zone) {
        Map<String, String> agentNames = agentNames();
        Map<String, String> people = new java.util.HashMap<>();
        users.listUsers().forEach(u -> people.put(u.id(), u.displayName() == null ? u.username() : u.displayName()));
        Map<String, String> titles = new java.util.HashMap<>();
        java.time.format.DateTimeFormatter at = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zone);
        StringBuilder csv = new StringBuilder("\uFEFFtime,person,use,agent,task,project,step,cli,model,input,cache_read,"
                + "cache_write,output,reasoning,total,cost_usd,cli_cost_usd,model_calls,tool_calls,peak_context,duration_s,"
                + "outcome,message_id,task_id,credits\n");
        for (UsageRecord r : source) {
            String title = r.taskId() == null ? "" : titles.computeIfAbsent(r.taskId(),
                    id -> tasks.findTask(id).map(com.superagent.core.task.Task::title).orElse(""));
            String project = r.projectId() == null ? "" : projectStore == null ? r.projectId()
                    : projectStore.find(r.projectId()).map(com.superagent.core.project.Project::name).orElse(r.projectId());
            List<Object> cells = List.of(at.format(r.at()), people.getOrDefault(r.user(), String.valueOf(r.user())), r.source(),
                    r.agentId() == null ? "" : agentNames.getOrDefault(r.agentId(), r.agentId()), title, project,
                    nz(r.step()), nz(r.cli()), nz(r.model()), r.input(), r.cacheRead(), r.cacheWrite(), r.output(), r.reasoning(),
                    r.total(), r.costUsd() == null ? "" : r.costUsd(), r.cliCostUsd() == null ? "" : r.cliCostUsd(), r.requests(),
                    r.toolCalls(), r.contextTokens(), r.durationMs() / 1000, nz(r.outcome()), nz(r.messageId()), nz(r.taskId()),
                    r.credits() == null ? "" : r.credits());
            csv.append(cells.stream().map(c -> csvCell(String.valueOf(c))).collect(java.util.stream.Collectors.joining(","))).append('\n');
        }
        return csv.toString();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** Quoted when it must be; a leading = + - @ is defused so a spreadsheet doesn't run it as a formula. */
    static String csvCell(String v) {
        String s = !v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0 && !v.matches("-?[0-9.]+") ? "'" + v : v;
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    /** Every model by what was spent on it from {@code from} to {@code to}, the system's own checks included. */
    public UsageDtos.ModelsPage models(Instant from, Instant to, int page, int size) {
        List<UsageRecord> records = loadForReport(activeReportMode(), null, from, to);
        List<UsageDtos.Total> ranked = new ArrayList<>(group(records, UsageRecord::model, m -> m));
        ranked.sort(Comparator.comparing((UsageDtos.Total t) -> t.costUsd() == null ? -1 : t.costUsd()).reversed()
                .thenComparing(Comparator.comparingLong(UsageDtos.Total::total).reversed()));
        java.util.Set<String> seen = new java.util.HashSet<>();
        ranked.forEach(t -> seen.add(t.key()));
        prices.candidates().stream().map(ModelPriceService.Candidate::id).filter(id -> !seen.contains(id)).sorted()
                .forEach(id -> ranked.add(sum(id, id, List.of())));
        int pageSize = Math.max(1, Math.min(size, 100));
        int pages = Math.max(1, (ranked.size() + pageSize - 1) / pageSize);
        int current = Math.min(Math.max(1, page), pages);
        Display d = display();
        return new UsageDtos.ModelsPage(d.totals(ranked.stream().skip((long) (current - 1) * pageSize).limit(pageSize).toList()),
                ranked.size(), current, pageSize, total(records).costUsd(), d.currency(), d.rate());
    }

    /**
     * Every person in the company ranked by what they spent from {@code from} to {@code to}, those who spent nothing
     * included (last, by name), one page at a time.
     */
    public UsageDtos.PeoplePage people(Instant from, Instant to, int page, int size) {
        GatewayReportMode mode = activeReportMode();
        List<UsageRecord> records = loadForReport(mode, null, from, to).stream().filter(r -> !SYSTEM.equals(r.user())).toList();
        java.time.Duration span = java.time.Duration.between(from, to);
        List<UsageRecord> before = loadForReport(mode, null, from.minus(span), from).stream()
                .filter(r -> !SYSTEM.equals(r.user())).toList();
        Map<String, String> names = new java.util.HashMap<>();
        List<com.superagent.core.user.User> all = users.listUsers();
        all.forEach(u -> names.put(u.id(), u.displayName() == null ? u.username() : u.displayName()));
        List<UsageDtos.Person> ranked = new ArrayList<>(UsageAnalysis.people(records, before,
                lookup(agentNames(), new java.util.HashMap<>(), names)));
        java.util.Set<String> seen = new java.util.HashSet<>();
        ranked.forEach(p -> seen.add(p.user()));
        all.stream().filter(u -> !seen.contains(u.id()))
                .sorted(Comparator.comparing(u -> names.getOrDefault(u.id(), u.id())))
                .forEach(u -> ranked.add(new UsageDtos.Person(u.id(), names.get(u.id()), null, null, 0, 0, null, 0, null,
                        null, 0, 0, 0, null)));
        int pageSize = Math.max(1, Math.min(size, 100));
        int pages = Math.max(1, (ranked.size() + pageSize - 1) / pageSize);
        int current = Math.min(Math.max(1, page), pages);
        Double usd = records.stream().allMatch(r -> r.costUsd() == null) ? null
                : records.stream().map(UsageRecord::costUsd).filter(java.util.Objects::nonNull).mapToDouble(Double::doubleValue).sum();
        Display d = display();
        return new UsageDtos.PeoplePage(ranked.stream().skip((long) (current - 1) * pageSize).limit(pageSize).toList(),
                ranked.size(), current, pageSize, usd, d.currency(), d.rate());
    }

    /** Usage from {@code from} to {@code to}: {@code user}'s own, or everyone's (null) with a breakdown by person. */
    public UsageDtos.Summary summary(String user, Instant from, Instant to, ZoneId zone) {
        GatewayReportMode mode = activeReportMode();
        List<UsageRecord> records = loadForReport(mode, user, from, to);
        Map<String, String> agentNames = agentNames();
        Map<String, String> names = new java.util.HashMap<>();
        if (user == null) {
            users.listUsers().forEach(u -> names.put(u.id(), u.displayName() == null ? u.username() : u.displayName()));
        }
        List<UsageDtos.Total> byDay = group(records, r -> LocalDate.ofInstant(r.at(), zone).toString(), d -> d);
        byDay = byDay.stream().sorted(Comparator.comparing(UsageDtos.Total::key)).toList();
        // Two kinds: a task's runs (its own and choosing its model), and everything else, by agent; and apart from
        // both, the system's own background checks, which are nobody's.
        List<UsageRecord> forSystem = records.stream().filter(r -> SYSTEM.equals(r.user())).toList();
        List<UsageRecord> people = records.stream().filter(r -> !SYSTEM.equals(r.user())).toList();
        List<UsageRecord> forTasks = people.stream().filter(r -> r.taskId() != null).toList();
        List<UsageRecord> forAgents = people.stream().filter(r -> r.taskId() == null).toList();
        Map<String, String> titles = new java.util.HashMap<>();
        forTasks.forEach(r -> titles.computeIfAbsent(r.taskId(), id -> tasks.findTask(id).map(com.superagent.core.task.Task::title).orElse(null)));
        java.util.function.UnaryOperator<String> root = rootTask(); // a subtask's runs show under its complex task
        forTasks.forEach(r -> titles.computeIfAbsent(root.apply(r.taskId()), id -> tasks.findTask(id).map(com.superagent.core.task.Task::title).orElse(null)));
        List<UsageDtos.Total> byTask = group(forTasks, r -> root.apply(r.taskId()), id -> titles.get(id) == null ? "" : titles.get(id));
        List<UsageDtos.Total> byAgent = group(forAgents, r -> r.agentId() == null ? "" : r.agentId(),
                a -> a.isEmpty() ? "" : agentNames.getOrDefault(a, ""));
        // Gateway settlements lack task/agent ids: they land in agentTotal (taskId null) under the payer.
        Map<String, String> projectNames = projectNames(user);
        boolean adminView = user == null;
        List<UsageDtos.Total> byProject = group(people, r -> r.projectId() == null ? "" : r.projectId(),
                id -> {
                    if (id.isEmpty()) {
                        return "";
                    }
                    String name = projectNames.get(id);
                    if (name != null) {
                        return name;
                    }
                    // Personal view: hide live names for projects the viewer is no longer in.
                    return adminView ? id : "";
                });
        java.time.Duration span = java.time.Duration.between(from, to);
        List<UsageRecord> before = loadForReport(mode, user, from.minus(span), from).stream()
                .filter(r -> !SYSTEM.equals(r.user())).toList();
        UsageDtos.Total system = total(forSystem);
        UsageDtos.Analysis analysis = UsageAnalysis.analyze(people, before,
                user == null && system.costUsd() != null ? system.costUsd() : 0, lookup(agentNames, titles, names), user == null);
        if (user == null && !forSystem.isEmpty()) {
            // The company view's "where it went" shows the system's own checks too: nobody's, but still the company's money.
            List<UsageDtos.Total> bySource = new ArrayList<>(group(records, UsageRecord::source, s -> s));
            bySource.sort(Comparator.comparing((UsageDtos.Total t) -> t.costUsd() == null ? -1 : t.costUsd()).reversed());
            analysis = new UsageDtos.Analysis(analysis.previous(), bySource, analysis.byProject(), analysis.top(),
                    analysis.insights(), analysis.metrics(), analysis.people());
        }
        Display d = display();
        UsageDtos.Analysis shown = analysis == null ? null : new UsageDtos.Analysis(d.total(analysis.previous()),
                d.totals(analysis.bySource()), d.totals(analysis.byProject()), analysis.top(), analysis.insights(),
                analysis.metrics(), analysis.people());
        return new UsageDtos.Summary(from, to, d.total(total(records)), d.total(total(forTasks)), d.total(total(forAgents)),
                d.totals(byDay), d.totals(latestFirst(byTask)), d.totals(byAgent), d.totals(group(records, UsageRecord::model, m -> m)),
                user == null ? d.totals(group(people, r -> r.user() == null ? "" : r.user(), u -> names.getOrDefault(u, u))) : List.of(),
                d.totals(byProject), d.total(system), d.totals(group(forSystem, r -> r.source() + "|" + r.model(), k -> k)), shown,
                mode.name(), d.currency(), d.rate(),
                d.total(total(records.stream().filter(UsageRecord::localAccount).toList())));
    }

    /**
     * The company's report mode ({@code GatewayPolicyService}, setting {@code gateway.report.mode}); {@code LEGACY}
     * (the CLI's own TOKENS) when no gateway policy is wired or it can't be read.
     */
    private GatewayReportMode activeReportMode() {
        if (reportPolicy == null) {
            return GatewayReportMode.LEGACY;
        }
        try {
            GatewayReportMode mode = reportPolicy.reportMode();
            return mode == null ? GatewayReportMode.LEGACY : mode;
        } catch (RuntimeException e) {
            log.warn("Could not read the gateway report mode, using LEGACY: {}", e.toString());
            return GatewayReportMode.LEGACY;
        }
    }

    /**
     * The rows a report reads. {@code GATEWAY_PRIMARY}: a run the gateway settled is reported from its gateway row,
     * and the CLI's row for that run is dropped (one or the other, never both); runs with no gateway settlement keep
     * the CLI's row. {@code LEGACY} / {@code SHADOW}: only the CLI's (and other non-gateway) rows; gateway rows stay
     * in the store for reconciliation.
     */
    static List<UsageRecord> reportRows(GatewayReportMode mode, List<UsageRecord> rows) {
        return UsageRows.reportRows(mode, rows);
    }

    private List<UsageRecord> loadForReport(GatewayReportMode mode, String user, Instant from, Instant to) {
        return reportRows(mode, store.between(user, from, to)).stream()
                // A historical unpriced alias shows the same reference price the task page does, so the pages agree.
                .map(this::withReferenceEstimate)
                .toList();
    }

    /**
     * What a person's runs cost in a window, priced as the usage page prices them: an unpriced model still uses up
     * their month, or a model with no price would be free and the quota would never bite.
     */
    @Override
    public double spend(String user, Instant from, Instant to) {
        return loadForReport(activeReportMode(), user, from, to).stream()
                .filter(r -> !r.localAccount())
                .map(UsageRecord::costUsd).filter(java.util.Objects::nonNull)
                .mapToDouble(Double::doubleValue).sum();
    }

    /**
     * Admin ({@code viewer == null}): all company project names via {@link com.superagent.core.project.ProjectStore}.
     * Personal: only membership via {@link com.superagent.core.project.ProjectAccess}; if that bean is absent,
     * return no names (do not fall back to the company-wide store).
     */
    private Map<String, String> projectNames(String viewer) {
        Map<String, String> names = new java.util.HashMap<>();
        if (viewer != null) {
            if (projects != null) {
                projects.projectsOf(viewer).forEach(p -> names.put(p.id(), p.name()));
            }
            return names;
        }
        if (projectStore != null) {
            projectStore.list().forEach(p -> names.put(p.id(), p.name()));
        }
        return names;
    }

    /** Names, tiers and the standard model's price, as the analysis reads them. */
    private UsageAnalysis.Lookup lookup(Map<String, String> agentNames, Map<String, String> titles, Map<String, String> names) {
        List<ModelPriceService.Candidate> offered = prices.candidates();
        Map<String, String> tiers = new java.util.HashMap<>();
        offered.forEach(c -> tiers.put(c.id(), ModelPriceService.TIERS.get(c.rank())));
        String standard = ModelPriceService.fallbackOrder(offered).stream().filter(id -> "standard".equals(tiers.get(id)))
                .findFirst().orElse(null);
        Map<String, String> people = new java.util.HashMap<>(names);
        if (people.isEmpty()) {
            users.listUsers().forEach(u -> people.put(u.id(), u.displayName() == null ? u.username() : u.displayName()));
        }
        return new UsageAnalysis.Lookup() {
            @Override public String agentName(String agentId) { return agentNames.getOrDefault(agentId, ""); }
            @Override public String taskTitle(String taskId) {
                return titles.computeIfAbsent(taskId, id -> tasks.findTask(id).map(com.superagent.core.task.Task::title).orElse(""));
            }
            @Override public String taskKind(String taskId) {
                return tasks.findTask(taskId).map(com.superagent.core.task.Task::flow).orElse("");
            }
            @Override public String userName(String user) { return user == null ? "" : people.getOrDefault(user, user); }
            @Override public String projectName(String projectId) {
                return projectStore == null ? projectId
                        : projectStore.find(projectId).map(com.superagent.core.project.Project::name).orElse(projectId);
            }
            @Override public String tier(String model) { return model == null ? null : tiers.get(model); }
            @Override public String standardModel() { return standard; }
            @Override public Double onStandard(UsageRecord r) {
                return standard == null ? null : cost(new TokenUsage(standard, r.input(), r.cacheRead(), r.cacheWrite(),
                        r.cacheWrite1h(), r.output(), r.reasoning(), null));
            }
        };
    }

    static UsageDtos.Total totalOf(List<UsageRecord> records) {
        return total(records);
    }

    static UsageDtos.Total sumOf(String key, String label, List<UsageRecord> records) {
        return sum(key, label, records);
    }

    private static List<UsageDtos.Total> latestFirst(List<UsageDtos.Total> rows) {
        return rows.stream().sorted(Comparator.comparing(UsageDtos.Total::lastAt, Comparator.nullsLast(Comparator.reverseOrder()))).toList();
    }

    private Map<String, String> agentNames() {
        Map<String, String> names = new java.util.HashMap<>();
        for (Agent a : agents.list()) {
            names.put(a.id(), a.name());
        }
        return names;
    }

    private UsageDtos.Row row(UsageRecord r, Map<String, String> agentNames) {
        String reference = r.costUsd() == null || r.model() == null ? null : prices.price(r.model())
                .map(ModelPriceService.Price::source).filter(source -> source != null && source.startsWith("reference:"))
                .map(source -> source.substring("reference:".length())).orElse(null);
        return new UsageDtos.Row(r.at(), r.source(), r.user(), r.agentId(),
                r.agentId() == null ? null : agentNames.get(r.agentId()), r.cli(), r.model(), r.input(), r.cacheRead(),
                r.cacheWrite(), r.output(), r.reasoning(), r.total(), r.costUsd(), r.cliCostUsd(), r.taskId(), r.messageId(),
                r.projectId(), r.step(), r.requests(), r.toolCalls(), r.durationMs(), r.contextTokens(), r.outcome(), reference,
                r.unpriced());
    }

    /** Totals per key, the most tokens first. */
    private static List<UsageDtos.Total> group(List<UsageRecord> records, Function<UsageRecord, String> key,
                                               Function<String, String> label) {
        Map<String, List<UsageRecord>> by = new LinkedHashMap<>();
        records.forEach(r -> by.computeIfAbsent(String.valueOf(key.apply(r)), k -> new ArrayList<>()).add(r));
        List<UsageDtos.Total> out = new ArrayList<>();
        by.forEach((k, list) -> out.add(sum(k, label.apply(k), list)));
        out.sort(Comparator.comparingLong(UsageDtos.Total::total).reversed());
        return out;
    }

    private static UsageDtos.Total total(List<UsageRecord> records) {
        return sum("total", "total", records);
    }

    private static UsageDtos.Total sum(String key, String label, List<UsageRecord> records) {
        long in = 0, read = 0, write = 0, out = 0, reasoning = 0;
        double usd = 0;
        boolean priced = false, partial = false;
        Map<String, Long> models = new java.util.HashMap<>();
        Instant last = null;
        for (UsageRecord r : records) {
            if (r.model() != null) {
                models.merge(r.model(), r.total(), Long::sum);
            }
            last = last == null || r.at().isAfter(last) ? r.at() : last;
            in += r.input();
            read += r.cacheRead();
            write += r.cacheWrite();
            out += r.output();
            reasoning += r.reasoning();
            if (r.costUsd() != null) {
                usd += r.costUsd();
                priced = true;
            } else {
                partial = true;
            }
        }
        List<String> used = models.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(Map.Entry::getKey).toList();
        return new UsageDtos.Total(key, label, in, read, write, out, reasoning, in + read + write + out,
                priced ? usd : null, partial, records.size(), used, last);
    }

    // --- aggregate readings (the admin dashboard and usage analytics; grouped in SQL) ---

    private UsageAggregateQuery aggQuery(Instant from, Instant to, ZoneId zone, java.util.Set<UsageGroup> groups,
                                         UsageDtos.Filter filter) {
        UsageAggregateQuery q = new UsageAggregateQuery(from, to, activeReportMode(), zone, groups, null, null, null,
                null, null, null);
        if (filter == null) {
            return q;
        }
        if (filter.dept() != null) {
            java.util.Set<String> members = usersInDept(filter.dept());
            if (filter.user() != null) {
                members = members.contains(filter.user()) ? java.util.Set.of(filter.user()) : java.util.Set.of();
            }
            q = q.withUsers(members);
        } else if (filter.user() != null) {
            q = q.withUsers(java.util.Set.of(filter.user()));
        }
        if (filter.agentId() != null) {
            q = q.withAgentId(filter.agentId());
        }
        if (filter.projectId() != null) {
            q = q.withProjectId(filter.projectId());
        }
        if (filter.taskId() != null) {
            q = q.withTaskId(filter.taskId());
        }
        if (filter.model() != null) {
            q = q.withModel(filter.model());
        }
        if (filter.source() != null) {
            q = q.withSource(filter.source());
        }
        return q;
    }

    /** The people whose primary department is {@code deptId}. */
    private java.util.Set<String> usersInDept(String deptId) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (org == null) {
            return out;
        }
        for (DepartmentMember m : org.memberships()) {
            if (m.primary() && deptId.equals(m.departmentId())) {
                out.add(m.userId());
            }
        }
        return out;
    }

    private List<UsageBucket> buckets(UsageAggregateQuery q) {
        return store.aggregate(q).stream().map(this::pricedBucket).toList();
    }

    /** The same reference-price estimate {@link #withReferenceEstimate} gives a row, applied to an unpriced bucket. */
    private UsageBucket pricedBucket(UsageBucket b) {
        if (b.runs() == 0 || b.priced() > 0 || b.model() == null || b.total() == 0) {
            return b;
        }
        Optional<ModelPriceService.Price> found = prices.price(b.model());
        if (found.isEmpty() || found.get().source() == null || !found.get().source().startsWith("reference:")) {
            return b;
        }
        Double est = cost(new TokenUsage(b.model(), b.input(), b.cacheRead(), b.cacheWrite(), b.cacheWrite1h(),
                b.output(), b.reasoning(), null));
        if (est == null) {
            return b;
        }
        return new UsageBucket(b.day(), b.hour(), b.user(), b.agentId(), b.projectId(), b.taskId(), b.model(),
                b.source(), b.step(), b.input(), b.cacheRead(), b.cacheWrite(), b.cacheWrite1h(), b.output(),
                b.reasoning(), b.runs(), b.runs(), est, b.chatReplies(), b.lastAt());
    }

    /** Adds buckets (one or several models for the same group) up into one total. */
    static UsageDtos.Total totalOfBuckets(String key, String label, List<UsageBucket> buckets) {
        long in = 0, read = 0, write = 0, out = 0, reasoning = 0;
        int runs = 0, priced = 0;
        double usd = 0;
        Instant last = null;
        Map<String, Long> models = new java.util.LinkedHashMap<>();
        for (UsageBucket b : buckets) {
            in += b.input();
            read += b.cacheRead();
            write += b.cacheWrite();
            out += b.output();
            reasoning += b.reasoning();
            runs += b.runs();
            priced += b.priced();
            if (b.costUsd() != null) {
                usd += b.costUsd();
            }
            if (b.model() != null) {
                models.merge(b.model(), b.total(), Long::sum);
            }
            if (b.lastAt() != null && (last == null || b.lastAt().isAfter(last))) {
                last = b.lastAt();
            }
        }
        List<String> used = models.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(Map.Entry::getKey).toList();
        return new UsageDtos.Total(key, label, in, read, write, out, reasoning, in + read + write + out,
                priced == 0 ? null : usd, priced < runs, runs, used, last);
    }

    private static Map<String, List<UsageBucket>> groupedBuckets(List<UsageBucket> buckets,
                                                                 Function<UsageBucket, String> key) {
        Map<String, List<UsageBucket>> by = new LinkedHashMap<>();
        for (UsageBucket b : buckets) {
            by.computeIfAbsent(key.apply(b), k -> new ArrayList<>()).add(b);
        }
        return by;
    }

    /** Buckets added up by key, the dearest first. */
    private List<UsageDtos.Total> totalsBy(List<UsageBucket> buckets, Function<UsageBucket, String> key,
                                           Function<String, String> label) {
        List<UsageDtos.Total> out = new ArrayList<>();
        groupedBuckets(buckets, key).forEach((k, list) -> out.add(totalOfBuckets(k, label.apply(k), list)));
        out.sort(Comparator.comparing((UsageDtos.Total t) -> t.costUsd() == null ? -1 : t.costUsd()).reversed()
                .thenComparing(Comparator.comparingLong(UsageDtos.Total::total).reversed()));
        return out;
    }

    private static final java.time.format.DateTimeFormatter HOUR_KEY =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:00");

    /** What was spent between {@code from} and {@code to} (the report mode's rows, priced), null when none is priced. */
    public Double spendBetween(Instant from, Instant to) {
        return totalOfBuckets("total", "total",
                buckets(UsageAggregateQuery.of(from, to, activeReportMode(), ZoneId.systemDefault()))).costUsd();
    }

    /** The period's usage by one dimension (day, user, agent, project, task, model, source, step), dearest first. */
    public List<UsageDtos.Total> breakdown(Instant from, Instant to, ZoneId zone, UsageGroup group) {
        List<UsageBucket> rows = buckets(UsageAggregateQuery.of(from, to, activeReportMode(), zone, group));
        Function<UsageBucket, String> key = switch (group) {
            case DAY -> b -> b.day() == null ? "" : b.day();
            case HOUR -> b -> b.hour() == null ? "" : b.hour();
            case USER -> b -> b.user() == null ? "" : b.user();
            case AGENT -> b -> b.agentId() == null ? "" : b.agentId();
            case PROJECT -> b -> b.projectId() == null ? "" : b.projectId();
            case TASK -> b -> b.taskId() == null ? "" : b.taskId();
            case MODEL -> b -> b.model() == null ? "" : b.model();
            case SOURCE -> b -> b.source() == null ? "" : b.source();
            case STEP -> b -> b.step() == null ? "" : b.step();
        };
        List<UsageDtos.Total> out = totalsBy(rows, key, k -> k);
        if (group == UsageGroup.DAY || group == UsageGroup.HOUR) {
            out = out.stream().sorted(Comparator.comparing(UsageDtos.Total::key)).toList();
        }
        return display().totals(out);
    }

    /** The filtered total of a period (tokens and cost), for one agent's profile and similar cards. */
    public UsageDtos.Total totalBetween(Instant from, Instant to, ZoneId zone, UsageDtos.Filter filter) {
        return display().total(totalOfBuckets("total", "total",
                buckets(aggQuery(from, to, zone, java.util.Set.of(), filter))));
    }

    /** Chat replies in a period under the same filters as {@link #totalBetween}. */
    public long chatRepliesBetween(Instant from, Instant to, ZoneId zone, UsageDtos.Filter filter) {
        return buckets(aggQuery(from, to, zone, java.util.Set.of(), filter)).stream()
                .mapToLong(UsageBucket::chatReplies).sum();
    }

    /** The number of chat replies (distinct message ids) run between {@code from} and {@code to}. */
    public long chatReplies(Instant from, Instant to) {
        return buckets(UsageAggregateQuery.of(from, to, activeReportMode(), ZoneId.systemDefault())).stream()
                .mapToLong(UsageBucket::chatReplies).sum();
    }

    private Map<String, String> userNames() {
        Map<String, String> names = new java.util.HashMap<>();
        users.listUsers().forEach(u -> names.put(u.id(),
                u.displayName() == null || u.displayName().isBlank() ? u.username() : u.displayName()));
        return names;
    }

    /** Choices for the usage analytics filters: people (with their primary department), departments, agents, models. */
    public UsageDtos.FilterOptions filterOptions() {
        Map<String, String> names = userNames();
        Map<String, String> primary = primaryDepartments();
        Map<String, String> deptNames = new LinkedHashMap<>();
        List<UsageDtos.FilterOption> depts = new ArrayList<>();
        if (org != null) {
            org.departments().forEach(d -> {
                deptNames.put(d.id(), d.name());
                depts.add(new UsageDtos.FilterOption(d.id(), d.name(), null));
            });
        }
        List<UsageDtos.FilterOption> userOptions = new ArrayList<>();
        users.listUsers().forEach(u -> userOptions.add(new UsageDtos.FilterOption(u.id(),
                names.getOrDefault(u.id(), u.id()), deptNames.get(primary.get(u.id())))));
        List<UsageDtos.FilterOption> agentOptions = new ArrayList<>();
        agents.list().stream().filter(a -> a.status() != AgentStatus.DELETED)
                .forEach(a -> agentOptions.add(new UsageDtos.FilterOption(a.id(), a.name(), names.get(a.owner()))));
        List<String> modelOptions = prices.candidates().stream().map(ModelPriceService.Candidate::id).sorted().toList();
        return new UsageDtos.FilterOptions(userOptions, depts, agentOptions, modelOptions);
    }

    private Map<String, String> primaryDepartments() {
        Map<String, String> out = new java.util.HashMap<>();
        if (org == null) {
            return out;
        }
        for (DepartmentMember m : org.memberships()) {
            if (m.primary()) {
                out.putIfAbsent(m.userId(), m.departmentId());
            }
        }
        return out;
    }

    private Double cacheSavings(List<UsageBucket> byModel) {
        double saved = 0;
        boolean any = false;
        for (UsageBucket b : byModel) {
            if (b.model() == null || b.cacheRead() == 0) {
                continue;
            }
            Optional<ModelPriceService.Price> found = prices.price(b.model());
            if (found.isEmpty()) {
                continue;
            }
            ModelPriceService.Price p = found.get();
            double read = p.cacheRead() != null ? p.cacheRead() : p.input() * CACHE_READ;
            saved += b.cacheRead() * Math.max(0, p.input() - read) / 1_000_000;
            any = true;
        }
        return any ? saved : null;
    }

    /** The usage analytics overview: total, the same-length period before, trend, split by source and model, cache. */
    public UsageDtos.Overview overview(Instant from, Instant to, ZoneId zone, UsageDtos.Filter filter) {
        java.time.Duration span = java.time.Duration.between(from, to);
        if (span.isNegative() || span.isZero()) {
            span = java.time.Duration.ofDays(1);
        }
        List<UsageBucket> all = buckets(aggQuery(from, to, zone, java.util.Set.of(), filter));
        UsageDtos.Total total = totalOfBuckets("total", "total", all);
        List<UsageBucket> before = buckets(aggQuery(from.minus(span), from, zone, java.util.Set.of(), filter));
        List<UsageBucket> bySource = buckets(aggQuery(from, to, zone, java.util.Set.of(UsageGroup.SOURCE), filter));
        List<UsageBucket> byModel = buckets(aggQuery(from, to, zone, java.util.Set.of(UsageGroup.MODEL), filter));
        List<UsageBucket> byDayRows = buckets(aggQuery(from, to, zone, java.util.Set.of(UsageGroup.DAY), filter));
        Map<String, List<UsageBucket>> dayBy = groupedBuckets(byDayRows, b -> b.day() == null ? "" : b.day());
        LocalDate firstDay = LocalDate.ofInstant(from, zone);
        LocalDate lastDay = LocalDate.ofInstant(to.minusNanos(1), zone);
        List<UsageDtos.Total> byDay = new ArrayList<>();
        for (LocalDate d = firstDay; !d.isAfter(lastDay); d = d.plusDays(1)) {
            String key = d.toString();
            byDay.add(totalOfBuckets(key, key, dayBy.getOrDefault(key, List.of())));
        }
        List<UsageDtos.Total> byHour = null;
        if (span.compareTo(java.time.Duration.ofHours(48)) <= 0) {
            List<UsageBucket> hourRows = buckets(aggQuery(from, to, zone, java.util.Set.of(UsageGroup.HOUR), filter));
            Map<String, List<UsageBucket>> hourBy = groupedBuckets(hourRows, b -> b.hour() == null ? "" : b.hour());
            byHour = new ArrayList<>();
            java.time.ZonedDateTime h = from.atZone(zone).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
            while (h.toInstant().isBefore(to)) {
                String key = HOUR_KEY.format(h);
                byHour.add(totalOfBuckets(key, key, hourBy.getOrDefault(key, List.of())));
                h = h.plusHours(1);
            }
        }
        long cacheBase = total.input() + total.cacheRead() + total.cacheWrite();
        double hit = cacheBase == 0 ? 0 : (double) total.cacheRead() / cacheBase;
        int created = 0, done = 0, failed = 0;
        for (com.superagent.core.task.Task t : tasks.listTasks()) {
            if (t.status() == com.superagent.core.task.TaskStatus.DELETED) {
                continue;
            }
            if (t.createdAt() != null && !t.createdAt().isBefore(from) && t.createdAt().isBefore(to)) {
                created++;
            }
            if (t.finishedAt() != null && !t.finishedAt().isBefore(from) && t.finishedAt().isBefore(to)) {
                if (t.status() == com.superagent.core.task.TaskStatus.DONE) {
                    done++;
                } else if (t.status() == com.superagent.core.task.TaskStatus.ERROR) {
                    failed++;
                }
            }
        }
        Display d = display();
        return new UsageDtos.Overview(from, to, d.total(total),
                d.total(totalOfBuckets("previous", "previous", before)),
                d.totals(totalsBy(bySource, b -> b.source() == null ? "" : b.source(), k -> k)),
                d.totals(byDay), d.totals(byHour),
                d.totals(totalsBy(byModel, b -> b.model() == null ? "" : b.model(), k -> k)),
                total.input(), total.cacheRead(), total.cacheWrite(), total.output(), total.reasoning(), hit,
                cacheSavings(byModel), new UsageDtos.TaskCount(created, done, failed), activeReportMode().name(),
                d.currency(), d.rate());
    }

    /**
     * People ({@code group=user}) or departments ({@code group=dept}) ranked by spend in the period, with the period
     * before, the last seven days' daily spend, this month's quota use and where the money went.
     */
    public UsageDtos.AnalyticsPeople peopleAnalytics(Instant from, Instant to, ZoneId zone, String group,
                                                     UsageDtos.Filter filter) {
        boolean byDept = "dept".equals(group);
        java.time.Duration span = java.time.Duration.between(from, to);
        if (span.isNegative() || span.isZero()) {
            span = java.time.Duration.ofDays(1);
        }
        Map<String, String> names = userNames();
        Map<String, String> primaryDept = primaryDepartments();
        Map<String, String> deptNames = new java.util.HashMap<>();
        List<String> allDeptIds = new ArrayList<>();
        if (org != null) {
            org.departments().forEach(dept -> {
                deptNames.put(dept.id(), dept.name());
                allDeptIds.add(dept.id());
            });
        }
        Function<String, String> keyOf = userId -> byDept
                ? primaryDept.getOrDefault(userId, "") : (userId == null ? "" : userId);

        List<UsageBucket> periodRows = buckets(aggQuery(from, to, zone,
                java.util.Set.of(UsageGroup.USER, UsageGroup.SOURCE), filter));
        List<UsageBucket> prevRows = buckets(aggQuery(from.minus(span), from, zone,
                java.util.Set.of(UsageGroup.USER), filter));
        LocalDate today = LocalDate.ofInstant(to.minusNanos(1), zone);
        Instant weekFrom = today.minusDays(6).atStartOfDay(zone).toInstant();
        Instant weekTo = today.plusDays(1).atStartOfDay(zone).toInstant();
        List<UsageBucket> dailyRows = buckets(aggQuery(weekFrom, weekTo.plusSeconds(1), zone,
                java.util.Set.of(UsageGroup.USER, UsageGroup.DAY), filter));
        java.time.YearMonth month = java.time.YearMonth.now(zone);
        Instant monthStart = month.atDay(1).atStartOfDay(zone).toInstant();
        Instant monthEnd = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
        boolean quotaApplies = from.isBefore(monthEnd) && to.isAfter(monthStart);
        List<UsageBucket> monthRows = quotaApplies
                ? buckets(aggQuery(monthStart, monthEnd, zone, java.util.Set.of(UsageGroup.USER), filter))
                : List.of();

        Map<String, List<UsageBucket>> periodByKey = new LinkedHashMap<>();
        for (UsageBucket b : periodRows) {
            if (SYSTEM.equals(b.user())) {
                continue;
            }
            periodByKey.computeIfAbsent(keyOf.apply(b.user()), k -> new ArrayList<>()).add(b);
        }
        Map<String, Double> prevByKey = new java.util.HashMap<>();
        for (UsageBucket b : prevRows) {
            if (SYSTEM.equals(b.user())) {
                continue;
            }
            prevByKey.merge(keyOf.apply(b.user()), sumCost(List.of(b)), Double::sum);
        }
        Map<String, Map<String, Double>> dailyByKey = new java.util.HashMap<>();
        for (UsageBucket b : dailyRows) {
            if (SYSTEM.equals(b.user()) || b.day() == null) {
                continue;
            }
            dailyByKey.computeIfAbsent(keyOf.apply(b.user()), k -> new java.util.HashMap<>())
                    .merge(b.day(), sumCost(List.of(b)), Double::sum);
        }
        Map<String, Double> monthUsed = new java.util.HashMap<>();
        for (UsageBucket b : monthRows) {
            if (SYSTEM.equals(b.user())) {
                continue;
            }
            monthUsed.merge(keyOf.apply(b.user()), sumCost(List.of(b)), Double::sum);
        }
        Map<String, Double> ownLimits = userQuotas == null ? Map.of() : userQuotas.ownLimits();
        double defaultLimit = settings == null ? 0 : settings.userMonthlyQuotaUsd();

        List<UsageDtos.AnalyticsPerson> items = new ArrayList<>();
        if (byDept) {
            java.util.Set<String> keys = new java.util.LinkedHashSet<>(periodByKey.keySet());
            if (org != null) {
                keys.addAll(allDeptIds);
                if (periodByKey.containsKey("") || names.keySet().stream().anyMatch(u -> !primaryDept.containsKey(u))) {
                    keys.add("");
                }
            } else {
                keys.add("");
            }
            for (String key : keys) {
                List<UsageBucket> rows = periodByKey.getOrDefault(key, List.of());
                String name = key.isEmpty() ? "未分配" : deptNames.getOrDefault(key, key);
                UsageDtos.AnalyticsPerson row = personRow(key, name, null, rows, prevByKey.get(key),
                        dailyByKey.get(key), today, null);
                if (org == null || !key.isEmpty() || !rows.isEmpty() || row.previousUsd() != null
                        || names.keySet().stream().anyMatch(u -> !primaryDept.containsKey(u))) {
                    items.add(row);
                }
            }
            if (org != null) {
                items.removeIf(p -> p.key().equals("") && p.costUsd() == null && p.bySource().isEmpty()
                        && names.keySet().stream().allMatch(primaryDept::containsKey));
            }
        } else {
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (String userId : names.keySet()) {
                seen.add(userId);
                Double quotaPct = quotaApplies ? quotaPct(monthUsed.get(userId), ownLimits.get(userId), defaultLimit) : null;
                items.add(personRow(userId, names.get(userId), deptName(primaryDept.get(userId), deptNames),
                        periodByKey.getOrDefault(userId, List.of()), prevByKey.get(userId),
                        dailyByKey.get(userId), today, quotaPct));
            }
            for (String userId : periodByKey.keySet()) {
                if (!seen.contains(userId)) {
                    Double quotaPct = quotaApplies ? quotaPct(monthUsed.get(userId), ownLimits.get(userId), defaultLimit) : null;
                    items.add(personRow(userId, userId, deptName(primaryDept.get(userId), deptNames),
                            periodByKey.get(userId), prevByKey.get(userId), dailyByKey.get(userId), today, quotaPct));
                }
            }
            items.sort(Comparator.comparing((UsageDtos.AnalyticsPerson p) -> p.costUsd() == null ? -1 : p.costUsd())
                    .reversed().thenComparing(p -> p.name() == null ? "" : p.name()));
        }
        double costSum = 0;
        boolean any = false;
        for (UsageBucket b : periodRows) {
            if (!SYSTEM.equals(b.user()) && b.costUsd() != null) {
                costSum += b.costUsd();
                any = true;
            }
        }
        Display d = display();
        return new UsageDtos.AnalyticsPeople(items, items.size(), any ? costSum : null, names.size(), quotaApplies,
                d.currency(), d.rate());
    }

    private static String deptName(String deptId, Map<String, String> deptNames) {
        return deptId == null ? null : deptNames.getOrDefault(deptId, deptId);
    }

    private Double quotaPct(Double used, Double own, double defaultLimit) {
        Double limit = own != null ? (own < 0 ? null : own) : defaultLimit > 0 ? defaultLimit : null;
        if (limit == null || limit <= 0) {
            return null;
        }
        return (used == null ? 0 : used) * 100 / limit;
    }

    private UsageDtos.AnalyticsPerson personRow(String key, String name, String dept, List<UsageBucket> rows,
                                                Double previousUsd, Map<String, Double> daily, LocalDate today,
                                                Double quotaPct) {
        UsageDtos.Total total = totalOfBuckets(key, name, rows);
        List<UsageDtos.Total> bySource = totalsBy(rows, b -> b.source() == null ? "" : b.source(), k -> k);
        List<Double> week = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            String day = today.minusDays(i).toString();
            week.add(daily == null || daily.get(day) == null ? 0.0 : daily.get(day));
        }
        return new UsageDtos.AnalyticsPerson(key, name, dept, total.costUsd(), previousUsd, week, quotaPct,
                display().totals(bySource), rows.stream().mapToLong(UsageBucket::chatReplies).sum(), total.total());
    }

    private static double sumCost(List<UsageBucket> buckets) {
        double sum = 0;
        for (UsageBucket b : buckets) {
            if (b.costUsd() != null) {
                sum += b.costUsd();
            }
        }
        return sum;
    }

    /** Agents and projects by spend; agents carry their owner and whether they are a SuperAgent. */
    public UsageDtos.AnalyticsAgents agentsAnalytics(Instant from, Instant to, ZoneId zone, UsageDtos.Filter filter) {
        Map<String, String> names = userNames();
        Map<String, Agent> agentMap = new java.util.HashMap<>();
        for (Agent a : agents.list()) {
            agentMap.put(a.id(), a);
        }
        List<UsageBucket> agentRows = buckets(aggQuery(from, to, zone, java.util.Set.of(UsageGroup.AGENT), filter));
        List<UsageDtos.AnalyticsAgent> agentList = new ArrayList<>();
        groupedBuckets(agentRows, b -> b.agentId() == null ? "" : b.agentId()).forEach((id, rows) -> {
            UsageDtos.Total t = totalOfBuckets(id, id, rows);
            Agent a = agentMap.get(id);
            String kind = id.isEmpty() ? "system" : a != null && a.isSuper() ? "superagent" : "agent";
            String name = id.isEmpty() ? "系统" : a != null ? a.name() : id;
            String ownerName = a == null || a.owner() == null ? null : names.getOrDefault(a.owner(), a.owner());
            long replies = rows.stream().mapToLong(UsageBucket::chatReplies).sum();
            long rounds = replies > 0 ? replies : t.runs();
            Double avg = rounds > 0 && t.costUsd() != null ? t.costUsd() / rounds : null;
            agentList.add(new UsageDtos.AnalyticsAgent(id, name, ownerName, kind, t.costUsd(), t.runs(), replies, avg,
                    t.total()));
        });
        agentList.sort(Comparator.comparing((UsageDtos.AnalyticsAgent a) -> a.costUsd() == null ? -1 : a.costUsd())
                .reversed().thenComparing(UsageDtos.AnalyticsAgent::name));
        List<UsageBucket> projectRows = buckets(aggQuery(from, to, zone, java.util.Set.of(UsageGroup.PROJECT), filter));
        Map<String, String> projectNames = projectNames(null);
        List<UsageDtos.AnalyticsAgent> projects = new ArrayList<>();
        groupedBuckets(projectRows, b -> b.projectId() == null ? "" : b.projectId()).forEach((id, rows) -> {
            if (id.isEmpty()) {
                return;
            }
            UsageDtos.Total t = totalOfBuckets(id, id, rows);
            long replies = rows.stream().mapToLong(UsageBucket::chatReplies).sum();
            long rounds = replies > 0 ? replies : t.runs();
            Double avg = rounds > 0 && t.costUsd() != null ? t.costUsd() / rounds : null;
            projects.add(new UsageDtos.AnalyticsAgent(id, projectNames.getOrDefault(id, id), null, "project",
                    t.costUsd(), t.runs(), replies, avg, t.total()));
        });
        projects.sort(Comparator.comparing((UsageDtos.AnalyticsAgent a) -> a.costUsd() == null ? -1 : a.costUsd())
                .reversed().thenComparing(UsageDtos.AnalyticsAgent::name));
        double sum = 0;
        boolean any = false;
        for (UsageBucket b : agentRows) {
            if (b.costUsd() != null) {
                sum += b.costUsd();
                any = true;
            }
        }
        Display d = display();
        return new UsageDtos.AnalyticsAgents(agentList, projects, any ? sum : null, d.currency(), d.rate());
    }

    /** The dearest tasks of the period, most expensive first. */
    public UsageDtos.AnalyticsTasks tasksAnalytics(Instant from, Instant to, ZoneId zone, UsageDtos.Filter filter,
                                                   int limit) {
        List<UsageBucket> rows = buckets(aggQuery(from, to, zone, java.util.Set.of(UsageGroup.TASK), filter));
        Map<String, List<UsageBucket>> by = groupedBuckets(rows, b -> b.taskId() == null ? "" : b.taskId());
        by.remove("");
        List<UsageDtos.Total> ranked = by.entrySet().stream()
                .map(e -> totalOfBuckets(e.getKey(), e.getKey(), e.getValue()))
                .sorted(Comparator.comparing((UsageDtos.Total t) -> t.costUsd() == null ? -1 : t.costUsd()).reversed())
                .toList();
        Map<String, String> names = userNames();
        int max = Math.max(1, Math.min(limit, 100));
        List<UsageDtos.AnalyticsTask> out = new ArrayList<>();
        for (UsageDtos.Total t : ranked.stream().limit(max).toList()) {
            com.superagent.core.task.Task task = tasks.findTask(t.key()).orElse(null);
            String user = task == null ? null : task.createdBy();
            out.add(new UsageDtos.AnalyticsTask(t.key(), task == null ? t.key() : task.title(),
                    task == null || task.status() == null ? null : task.status().name(), user,
                    user == null ? null : names.getOrDefault(user, user), task == null ? null : task.flow(),
                    t.costUsd(), t.runs(), t.models(), task == null ? null : task.createdAt(),
                    task == null ? null : task.finishedAt()));
        }
        double sum = 0;
        boolean any = false;
        for (UsageBucket b : rows) {
            if (b.costUsd() != null) {
                sum += b.costUsd();
                any = true;
            }
        }
        Display d = display();
        return new UsageDtos.AnalyticsTasks(out, any ? sum : null, d.currency(), d.rate());
    }

    private Map<String, String> modelTiers() {
        Map<String, String> tiers = new java.util.HashMap<>();
        prices.candidates().forEach(c -> {
            String tier = ModelPriceService.TIERS.get(c.rank());
            if (tier != null) {
                tiers.put(c.id(), tier);
            }
        });
        return tiers;
    }

    /** Models by spend and the same rolled up by tier. */
    public UsageDtos.AnalyticsModels modelsAnalytics(Instant from, Instant to, ZoneId zone, UsageDtos.Filter filter) {
        List<UsageBucket> rows = buckets(aggQuery(from, to, zone, java.util.Set.of(UsageGroup.MODEL), filter));
        Map<String, String> tiers = modelTiers();
        Map<String, List<UsageBucket>> by = groupedBuckets(rows, b -> b.model() == null ? "" : b.model());
        double costSum = sumCost(rows);
        boolean any = rows.stream().anyMatch(b -> b.costUsd() != null);
        List<UsageDtos.AnalyticsModel> items = new ArrayList<>();
        by.forEach((model, list) -> {
            UsageDtos.Total t = totalOfBuckets(model, model, list);
            String tier = tiers.getOrDefault(model, "other");
            double share = t.costUsd() == null || costSum <= 0 ? 0 : t.costUsd() / costSum;
            Double avg = t.runs() > 0 && t.costUsd() != null ? t.costUsd() / t.runs() : null;
            items.add(new UsageDtos.AnalyticsModel(model, tier, t.costUsd(), t.runs(), share, avg, t.total()));
        });
        items.sort(Comparator.comparing((UsageDtos.AnalyticsModel m) -> m.costUsd() == null ? -1 : m.costUsd())
                .reversed().thenComparing(UsageDtos.AnalyticsModel::model));
        List<UsageDtos.AnalyticsTier> tierRows = new ArrayList<>();
        for (String tier : List.of("basic", "standard", "advanced", "other")) {
            List<UsageBucket> list = rows.stream()
                    .filter(b -> tier.equals(tiers.getOrDefault(b.model() == null ? "" : b.model(), "other")))
                    .toList();
            if (list.isEmpty()) {
                continue;
            }
            UsageDtos.Total t = totalOfBuckets(tier, tier, list);
            double share = t.costUsd() == null || costSum <= 0 ? 0 : t.costUsd() / costSum;
            tierRows.add(new UsageDtos.AnalyticsTier(tier, t.costUsd(), t.runs(), share));
        }
        Display d = display();
        return new UsageDtos.AnalyticsModels(items, tierRows, any ? costSum : null, d.currency(), d.rate());
    }

    /** One page of usage rows (newest first) and the cost of all matching rows. */
    public UsageDtos.RowPage detail(Instant from, Instant to, ZoneId zone, UsageDtos.Filter filter, int page, int size) {
        List<UsageRecord> rows = filtered(loadForReport(activeReportMode(),
                filter == null ? null : filter.user(), from, to), filter);
        rows.sort(Comparator.comparing(UsageRecord::at).reversed());
        double cost = 0;
        boolean any = false;
        for (UsageRecord r : rows) {
            if (r.costUsd() != null) {
                cost += r.costUsd();
                any = true;
            }
        }
        int pageSize = Math.max(1, Math.min(size, 200));
        int current = Math.max(1, page);
        Map<String, String> agentNames = agentNames();
        List<UsageDtos.Row> items = rows.stream().skip((long) (current - 1) * pageSize).limit(pageSize)
                .map(r -> row(r, agentNames)).toList();
        Display d = display();
        return new UsageDtos.RowPage(items, rows.size(), current, pageSize, any ? cost : null, d.currency(), d.rate());
    }

    private List<UsageRecord> filtered(List<UsageRecord> source, UsageDtos.Filter filter) {
        List<UsageRecord> rows = new ArrayList<>();
        java.util.Set<String> deptUsers = filter == null || filter.dept() == null ? null : usersInDept(filter.dept());
        for (UsageRecord r : source) {
            if (filter != null) {
                if (filter.user() != null && !filter.user().equals(r.user())) {
                    continue;
                }
                if (deptUsers != null && !deptUsers.contains(r.user())) {
                    continue;
                }
                if (filter.agentId() != null && !filter.agentId().equals(r.agentId() == null ? "" : r.agentId())) {
                    continue;
                }
                if (filter.projectId() != null && !filter.projectId().equals(r.projectId() == null ? "" : r.projectId())) {
                    continue;
                }
                if (filter.taskId() != null && !filter.taskId().equals(r.taskId() == null ? "" : r.taskId())) {
                    continue;
                }
                if (filter.model() != null && !filter.model().equals(r.model())) {
                    continue;
                }
                if (filter.source() != null && !filter.source().equals(r.source())) {
                    continue;
                }
            }
            rows.add(r);
        }
        return rows;
    }

    /** Every matching record from {@code from} to {@code to} as CSV. */
    public String exportCsv(Instant from, Instant to, ZoneId zone, UsageDtos.Filter filter) {
        return csvBody(filtered(loadForReport(activeReportMode(),
                filter == null ? null : filter.user(), from, to), filter), zone);
    }

}

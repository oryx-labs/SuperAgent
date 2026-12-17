package com.superagent.cost;

import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationPublisher;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.settings.SystemSettingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Watches what the vendors charge: every time prices are refreshed or set by hand, the current list prices are
 * compared with the last snapshot, and a rise becomes an alert — a tier's recommended model may have changed under
 * the company's feet. Drops are recorded but not announced. Nothing is switched automatically: the task's own model
 * choice already follows the updated prices, and the default model is the admin's to change.
 */
@Service
public class ModelPriceWatch {

    private static final Logger log = LoggerFactory.getLogger(ModelPriceWatch.class);
    static final String SNAPSHOT = "cost.price.snapshot";
    static final String CHANGES = "cost.price.changes";
    /** A change smaller than this is rounding in the vendor's list, not news. */
    static final double RECORD = 0.01;
    /** A rise this large is worth an alert. */
    static final double ANNOUNCE = 0.10;
    /** Changes kept for the page; older ones fall off. */
    static final int KEEP = 50;

    private final SystemSettingStore store;
    private NotificationPublisher publisher; // null in tests

    public ModelPriceWatch(SystemSettingStore store) {
        this.store = store;
    }

    @Autowired(required = false)
    void setPublisher(NotificationPublisher publisher) {
        this.publisher = publisher;
    }

    /** One model's list price moving between two readings; {@code change} is the input price's relative move. */
    public record Change(String model, double beforeInput, double beforeOutput, double afterInput, double afterOutput,
                         double change, Instant at) {
    }

    /**
     * Compares the current prices with the last snapshot, keeps the changes and announces the rises. Called after a
     * catalogue refresh and after a manual price change, so the comparison is always against the previous reading.
     */
    public List<Change> compare(ModelPriceService prices) {
        Map<String, double[]> before = parse(store.all().get(SNAPSHOT));
        Map<String, double[]> after = new LinkedHashMap<>();
        List<Change> changes = new ArrayList<>();
        Instant now = Instant.now();
        for (var e : prices.currentPrices().entrySet()) {
            double[] was = before.get(e.getKey());
            double[] is = new double[]{e.getValue().input(), e.getValue().output()};
            after.put(e.getKey(), is);
            if (was == null) {
                continue; // priced for the first time: nothing to compare it with
            }
            double change = was[0] <= 0 ? 0 : (is[0] - was[0]) / was[0];
            if (Math.abs(change) >= RECORD) {
                changes.add(new Change(e.getKey(), was[0], was[1], is[0], is[1], change, now));
            }
        }
        store.put(SNAPSHOT, encodeSnapshot(after));
        if (!changes.isEmpty()) {
            store.put(CHANGES, encodeChanges(changes));
            changes.stream().filter(c -> c.change() >= ANNOUNCE).forEach(this::announce);
        }
        return changes;
    }

    private void announce(Change c) {
        if (publisher == null) {
            return;
        }
        try {
            publisher.publish(NotificationMessage.alert("cost", NotificationSeverity.MINOR,
                    String.format(Locale.ROOT, "模型 %s 调价：输入 %.2f → %.2f，输出 %.2f → %.2f（%s %.0f%%）",
                            c.model(), c.beforeInput(), c.afterInput(), c.beforeOutput(), c.afterOutput(),
                            c.change() > 0 ? "涨" : "降", Math.abs(c.change()) * 100),
                    "按新价格，该档推荐（这一档里最便宜的可用模型）可能已经变了。到「模型列表」看推荐与档位，"
                            + "需要时把默认模型换掉。", "cost:price:" + c.model()));
        } catch (RuntimeException e) {
            log.warn("could not announce the price change of {}: {}", c.model(), e.getMessage());
        }
    }

    /** The changes kept for the page, newest first. */
    public List<Change> recent() {
        String stored = store.all().get(CHANGES);
        List<Change> out = new ArrayList<>();
        if (stored == null || stored.isBlank()) {
            return out;
        }
        for (String line : stored.split("\\n")) {
            String[] parts = line.split("\\|", -1);
            if (parts.length != 6) {
                continue;
            }
            try {
                out.add(new Change(parts[0], Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                        Double.parseDouble(parts[3]), Double.parseDouble(parts[4]),
                        Double.parseDouble(parts[5]), Instant.now()));
            } catch (NumberFormatException e) {
                log.warn("skipping a malformed price change line: {}", line);
            }
        }
        return out;
    }

    private static Map<String, double[]> parse(String text) {
        Map<String, double[]> out = new LinkedHashMap<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        for (String line : text.split("\\n")) {
            String[] parts = line.split("\\|", -1);
            if (parts.length != 3) {
                continue;
            }
            try {
                out.put(parts[0], new double[]{Double.parseDouble(parts[1]), Double.parseDouble(parts[2])});
            } catch (NumberFormatException e) {
                log.warn("skipping a malformed price snapshot line: {}", line);
            }
        }
        return out;
    }

    private static String encodeSnapshot(Map<String, double[]> prices) {
        StringBuilder out = new StringBuilder();
        prices.forEach((model, p) -> out.append(model).append('|').append(p[0]).append('|').append(p[1]).append('\n'));
        return out.toString().strip();
    }

    private static String encodeChanges(List<Change> changes) {
        StringBuilder out = new StringBuilder();
        int from = Math.max(0, changes.size() - KEEP);
        for (Change c : changes.subList(from, changes.size())) {
            out.append(c.model()).append('|').append(c.beforeInput()).append('|').append(c.beforeOutput()).append('|')
                    .append(c.afterInput()).append('|').append(c.afterOutput()).append('|').append(c.change())
                    .append('\n');
        }
        return out.toString().strip();
    }
}

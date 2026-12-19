package com.superagent.event.channel;

import com.superagent.core.channel.ChannelHealth;
import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationPublisher;
import com.superagent.core.notify.NotificationSeverity;
import com.superagent.core.tenant.TenantContext;
import com.superagent.platform.tenant.CompanyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A company's IM channel gone wrong: its connection reports an error, or sends keep failing with none getting
 * through. Raised through the notification module, cleared when the channel recovers.
 */
@Component
public class ChannelAlertDetector {

    private static final Logger log = LoggerFactory.getLogger(ChannelAlertDetector.class);
    /** Failed sends since the last look, with none sent, that count as the channel not delivering. */
    static final int FAILED_SENDS = 3;

    private final ChannelHealthService health;
    private final CompanyService companies;
    private final ObjectProvider<NotificationPublisher> publisher;
    private final Map<String, long[]> seen = new ConcurrentHashMap<>(); // company/channel → {outbound, failures}

    private com.superagent.cluster.ClusterJobService cluster; // null in tests: runs on this node

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCluster(com.superagent.cluster.ClusterJobService cluster) {
        this.cluster = cluster;
    }

    public ChannelAlertDetector(ChannelHealthService health, CompanyService companies,
                                ObjectProvider<NotificationPublisher> publisher) {
        this.health = health;
        this.companies = companies;
        this.publisher = publisher;
    }

    @Scheduled(fixedDelayString = "${superagent.notify.channel-check-ms:300000}")
    public void tick() {
        com.superagent.cluster.ClusterJobs.run(cluster, "job:channel-alert", this::tickOnce);
    }

    private void tickOnce() {
        NotificationPublisher p = publisher.getIfAvailable();
        if (p == null) {
            return;
        }
        companies.forEach(() -> {
            try {
                check(p);
            } catch (RuntimeException e) {
                log.warn("channel alert check failed: {}", e.getMessage());
            }
        });
    }

    void check(NotificationPublisher p) {
        String company = TenantContext.require();
        for (ChannelHealth h : health.all()) {
            if (h.status() == null) {
                continue; // not set up in this company
            }
            String down = "channel:" + h.channel() + ":down";
            if ("error".equals(h.status())) {
                p.publish(NotificationMessage.alert("channel", NotificationSeverity.MAJOR,
                        "渠道「" + h.channel() + "」连接出错",
                        (h.lastError() == null ? "" : h.lastError() + "。") + "消息收不到也发不出，到「系统设置 → 办公软件」检查应用配置。",
                        down));
            } else if ("connected".equals(h.status()) || "webhook".equals(h.status())) {
                p.resolve(down, "渠道「" + h.channel() + "」已恢复连接。");
            }

            long[] before = seen.put(company + "/" + h.channel(), new long[] {h.outbound(), h.failures()});
            if (before == null) {
                continue; // first look since start: nothing to compare
            }
            String failing = "channel:" + h.channel() + ":send";
            long sent = h.outbound() - before[0];
            long failed = h.failures() - before[1];
            if (failed >= FAILED_SENDS && sent == 0) {
                p.publish(NotificationMessage.alert("channel", NotificationSeverity.MAJOR,
                        "渠道「" + h.channel() + "」连续发送失败",
                        "最近一次检查以来失败 " + failed + " 条、成功 0 条。到「可观测」看 channel:" + h.channel()
                                + " 的投递记录。", failing));
            } else if (sent > 0) {
                p.resolve(failing, "渠道「" + h.channel() + "」又能发出消息了。");
            }
        }
    }
}

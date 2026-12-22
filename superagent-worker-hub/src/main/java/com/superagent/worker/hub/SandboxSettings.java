package com.superagent.worker.hub;

import com.superagent.core.settings.SystemSettingStore;
import org.springframework.stereotype.Service;

/**
 * The company's settings for persistent sandboxes: one per employee, one per project, recorded up-front and started
 * on first use. They apply where the isolation level is strong (docker, gvisor, microvm); weaker levels keep the
 * per-run workspace and have no sandbox lifecycle.
 */
@Service
public class SandboxSettings {

    static final String IDLE_STOP = "sandbox.idle-stop-minutes";
    static final String AUTO_DESTROY = "sandbox.auto-destroy";
    static final String DESTROY_AFTER_DAYS = "sandbox.destroy-after-days";
    static final String CPUS = "sandbox.cpus";
    static final String MEMORY_MB = "sandbox.memory-mb";
    static final String DISK_GB = "sandbox.disk-gb";
    static final String MAX_RUNS = "sandbox.max-runs";
    static final String COST_PER_HOUR = "sandbox.cost-per-hour";

    public static final int DEFAULT_IDLE_STOP_MINUTES = 30;
    public static final boolean DEFAULT_AUTO_DESTROY = false;
    public static final int DEFAULT_DESTROY_AFTER_DAYS = 7;
    public static final double DEFAULT_CPUS = 2;
    public static final int DEFAULT_MEMORY_MB = 2048;
    public static final int DEFAULT_DISK_GB = 5;
    public static final int DEFAULT_MAX_RUNS = 2;
    public static final double DEFAULT_COST_PER_HOUR = 0;

    private final SystemSettingStore settings;

    public SandboxSettings(SystemSettingStore settings) {
        this.settings = settings;
    }

    /** Minutes a running sandbox may sit idle before it is stopped; 0: never. */
    public int idleStopMinutes() {
        return integer(IDLE_STOP, DEFAULT_IDLE_STOP_MINUTES);
    }

    public void setIdleStopMinutes(int minutes) {
        if (minutes < 0 || minutes > 7 * 24 * 60) {
            throw new IllegalArgumentException("空闲回收时间要在 0 到 10080 分钟（7 天）之间，0 表示不回收");
        }
        settings.put(IDLE_STOP, String.valueOf(minutes));
    }

    /** Whether a sandbox unused for {@link #destroyAfterDays()} days is removed; off by default. */
    public boolean autoDestroy() {
        return "true".equals(settings.all().get(AUTO_DESTROY));
    }

    public void setAutoDestroy(boolean on) {
        settings.put(AUTO_DESTROY, String.valueOf(on));
    }

    public int destroyAfterDays() {
        return integer(DESTROY_AFTER_DAYS, DEFAULT_DESTROY_AFTER_DAYS);
    }

    public void setDestroyAfterDays(int days) {
        if (days < 1 || days > 3650) {
            throw new IllegalArgumentException("自动销毁天数要在 1 到 3650 天之间");
        }
        settings.put(DESTROY_AFTER_DAYS, String.valueOf(days));
    }

    public double cpus() {
        return decimal(CPUS, DEFAULT_CPUS);
    }

    public void setCpus(double cpus) {
        if (cpus < 0.5 || cpus > 64) {
            throw new IllegalArgumentException("CPU 数量要在 0.5 到 64 之间");
        }
        settings.put(CPUS, String.valueOf(cpus));
    }

    public int memoryMb() {
        return integer(MEMORY_MB, DEFAULT_MEMORY_MB);
    }

    public void setMemoryMb(int mb) {
        if (mb < 256 || mb > 65536) {
            throw new IllegalArgumentException("内存要在 256 到 65536 MB 之间");
        }
        settings.put(MEMORY_MB, String.valueOf(mb));
    }

    public int diskGb() {
        return integer(DISK_GB, DEFAULT_DISK_GB);
    }

    public void setDiskGb(int gb) {
        if (gb < 1 || gb > 1024) {
            throw new IllegalArgumentException("磁盘要在 1 到 1024 GB 之间");
        }
        settings.put(DISK_GB, String.valueOf(gb));
    }

    public int maxRuns() {
        return integer(MAX_RUNS, DEFAULT_MAX_RUNS);
    }

    public void setMaxRuns(int runs) {
        if (runs < 1 || runs > 16) {
            throw new IllegalArgumentException("并发运行数要在 1 到 16 之间");
        }
        settings.put(MAX_RUNS, String.valueOf(runs));
    }

    /** Price charged per running hour of a sandbox; 0: not priced. */
    public double costPerHour() {
        return decimal(COST_PER_HOUR, DEFAULT_COST_PER_HOUR);
    }

    public void setCostPerHour(double cost) {
        if (cost < 0 || cost > 100000) {
            throw new IllegalArgumentException("每小时费用不能为负");
        }
        settings.put(COST_PER_HOUR, String.valueOf(cost));
    }

    private int integer(String key, int fallback) {
        String v = settings.all().get(key);
        if (v == null || v.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(v.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private double decimal(String key, double fallback) {
        String v = settings.all().get(key);
        if (v == null || v.isBlank()) {
            return fallback;
        }
        try {
            double d = Double.parseDouble(v.strip());
            return Double.isFinite(d) ? d : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}

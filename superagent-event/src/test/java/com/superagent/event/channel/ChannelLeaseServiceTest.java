package com.superagent.event.channel;

import com.superagent.core.channel.ChannelLeaseStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** One instance holds the lease; another takes it only after it expires, and the old holder stops owning it. */
class ChannelLeaseServiceTest {

    private static final class FakeLease implements ChannelLeaseStore {
        String holder;
        Instant expires = Instant.EPOCH;
        long version;

        @Override
        public long acquire(String channel, String instance, Instant now, Instant expiresAt) {
            if (holder == null || !expires.isAfter(now) || holder.equals(instance)) {
                holder = instance;
                expires = expiresAt;
                version++;
                return version;
            }
            return 0;
        }

        @Override
        public boolean renew(String channel, String instance, Instant now, Instant expiresAt) {
            if (instance.equals(holder) && expires.isAfter(now)) {
                expires = expiresAt;
                return true;
            }
            return false;
        }

        @Override
        public boolean owns(String channel, String instance, Instant now) {
            return instance.equals(holder) && expires.isAfter(now);
        }

        @Override
        public boolean owns(String channel, String instance, Instant now, long fencingVersion) {
            return owns(channel, instance, now) && version == fencingVersion;
        }
    }

    @Test
    void onlyOneInstanceHoldsTheLeaseUntilItExpires() {
        FakeLease store = new FakeLease();
        ChannelLeaseService a = new ChannelLeaseService(store);
        ChannelLeaseService b = new ChannelLeaseService(store);

        long aVersion = a.acquire("feishu");
        assertThat(aVersion).isPositive();
        assertThat(b.acquire("feishu")).isZero();
        assertThat(a.owns("feishu")).isTrue();
        assertThat(a.owns("feishu", aVersion)).isTrue();
        assertThat(b.owns("feishu")).isFalse();

        store.expires = Instant.EPOCH; // the holder stopped renewing
        long bVersion = b.acquire("feishu");
        assertThat(bVersion).isGreaterThan(aVersion);
        assertThat(a.owns("feishu")).isFalse();
        assertThat(a.owns("feishu", aVersion)).isFalse(); // the old fencing version no longer owns it
        assertThat(b.owns("feishu", bVersion)).isTrue();
    }

    @Test
    void renewalKeepsTheLeaseAndAnotherInstanceStillCannotTakeIt() {
        FakeLease store = new FakeLease();
        ChannelLeaseService a = new ChannelLeaseService(store);
        ChannelLeaseService b = new ChannelLeaseService(store);

        long version = a.acquire("dingtalk");
        assertThat(version).isPositive();
        assertThat(a.renew("dingtalk")).isTrue();
        assertThat(a.owns("dingtalk", version)).isTrue();
        assertThat(b.acquire("dingtalk")).isZero();
        assertThat(b.renew("dingtalk")).isFalse();
    }
}

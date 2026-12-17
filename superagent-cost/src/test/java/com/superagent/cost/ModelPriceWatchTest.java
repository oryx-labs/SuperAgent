package com.superagent.cost;

import com.superagent.core.notify.NotificationMessage;
import com.superagent.core.notify.NotificationPublisher;
import com.superagent.core.settings.SystemSettingStore;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Prices are compared with the last reading: a rise is recorded and announced, a drop is only recorded. */
class ModelPriceWatchTest {

    private final Map<String, String> rows = new HashMap<>();
    private final SystemSettingStore store = new SystemSettingStore() {
        @Override public Map<String, String> all() { return new HashMap<>(rows); }
        @Override public void put(String key, String value) { rows.put(key, value == null ? "" : value); }
    };
    private final ModelPriceService prices = mock(ModelPriceService.class);
    private final NotificationPublisher publisher = mock(NotificationPublisher.class);
    private final ModelPriceWatch watch = new ModelPriceWatch(store);

    @Test
    void theFirstReadingOnlySetsTheSnapshot() {
        priced(1, 2);

        assertThat(watch.compare(prices)).isEmpty();
        assertThat(rows.get(ModelPriceWatch.SNAPSHOT)).isEqualTo("m|1.0|2.0");
        verify(publisher, never()).publish(any());
    }

    @Test
    void aRiseOfTenPercentIsAnnouncedAndKeptForThePage() {
        watch.setPublisher(publisher);
        priced(1, 2);
        watch.compare(prices);

        priced(1.2, 2.4);
        var changes = watch.compare(prices);

        assertThat(changes).singleElement().satisfies(c -> {
            assertThat(c.model()).isEqualTo("m");
            assertThat(c.change()).isCloseTo(0.2, org.assertj.core.api.Assertions.within(1e-9));
        });
        verify(publisher).publish(any());
        assertThat(watch.recent()).singleElement().satisfies(c -> assertThat(c.afterInput()).isEqualTo(1.2));
    }

    @Test
    void aSmallMoveOrADropIsRecordedButNotAnnounced() {
        watch.setPublisher(publisher);
        priced(1, 2);
        watch.compare(prices);

        priced(0.9, 2); // 10% cheaper: worth seeing, not worth waking anyone
        var changes = watch.compare(prices);

        assertThat(changes).singleElement().satisfies(c -> assertThat(c.change()).isCloseTo(-0.1, org.assertj.core.api.Assertions.within(1e-9)));
        verify(publisher, never()).publish(any(NotificationMessage.class));
        assertThat(watch.recent()).hasSize(1);
    }

    @Test
    void aModelThatNoLongerHasAPriceIsLeftOutOfTheNextReading() {
        priced(1, 2);
        watch.compare(prices);
        when(prices.currentPrices()).thenReturn(Map.of());

        assertThat(watch.compare(prices)).isEmpty();
        assertThat(rows.get(ModelPriceWatch.SNAPSHOT)).isEmpty();
    }

    private void priced(double input, double output) {
        when(prices.currentPrices()).thenReturn(Map.of("m",
                new ModelPriceService.Price(input, output, null, null, "list")));
    }
}

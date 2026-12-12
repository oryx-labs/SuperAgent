package com.superagent.event.channel;

import com.superagent.core.channel.ChannelBindAttemptStore;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.EventSourceStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bind codes and the link table: a correct code links, wrong guesses lock, a platform account moves from its
 * previous owner, and phone matching never undoes a bind code.
 */
class ChannelIdentityServiceTest {

    private final Map<String, EventSource> stored = new ConcurrentHashMap<>();

    private final EventSourceStore links = new EventSourceStore() {
        @Override
        public Optional<EventSource> find(String owner, String type) {
            return Optional.ofNullable(stored.get(owner + "/" + type));
        }

        @Override
        public List<EventSource> listEnabled(String type) {
            return stored.values().stream().filter(s -> type.equals(s.type()) && s.enabled()).toList();
        }

        @Override
        public List<EventSource> list() {
            return List.copyOf(stored.values());
        }

        @Override
        public void save(EventSource source) {
            stored.put(source.owner() + "/" + source.type(), source);
        }
    };

    private final ChannelIdentityService identities = new ChannelIdentityService(links);

    private void waitingToBind(String owner, String type, String code) {
        links.save(EventSource.create(owner, type, "app-1", null, code, "09:00", "Asia/Shanghai", LocalDate.now()));
    }

    @Test
    void aCorrectCodeLinksTheSenderAndUsesUpTheCode() {
        waitingToBind("u1", EventSource.FEISHU, "ABC12345");

        ChannelIdentityService.BindResult r =
                identities.bind(EventSource.FEISHU, "acme", "app-1", "open-1", " 绑定 abc12345 ");

        assertThat(r.outcome()).isEqualTo(ChannelIdentityService.Bind.LINKED);
        assertThat(r.owner()).isEqualTo("u1");
        assertThat(identities.owners(EventSource.FEISHU, "app-1")).containsEntry("open-1", "u1");
        assertThat(links.find("u1", EventSource.FEISHU).orElseThrow().bindCode()).isNull();
    }

    @Test
    void fiveWrongGuessesLockTheSender() {
        for (int i = 0; i < ChannelIdentityService.MAX_BIND_FAILURES; i++) {
            assertThat(identities.bind(EventSource.DINGTALK, "acme", "app", "u", "绑定 00000000").outcome())
                    .isEqualTo(ChannelIdentityService.Bind.BAD_CODE);
        }
        assertThat(identities.bind(EventSource.DINGTALK, "acme", "app", "u", "绑定 11111111").outcome())
                .isEqualTo(ChannelIdentityService.Bind.LOCKED);
        // another company's sender is counted separately
        assertThat(identities.bind(EventSource.DINGTALK, "globex", "app", "u", "绑定 00000000").outcome())
                .isEqualTo(ChannelIdentityService.Bind.BAD_CODE);
    }

    @Test
    void anAccountBelongsToOneEmployee() {
        identities.link(EventSource.WECOM, "corp", "u1", "wx-1", true);
        identities.link(EventSource.WECOM, "corp", "u2", "wx-1", true);

        assertThat(links.find("u1", EventSource.WECOM).orElseThrow().ownerExternalId()).isNull();
        assertThat(identities.ownerOf(EventSource.WECOM, "corp", "wx-1")).contains("u2");
    }

    @Test
    void phoneMatchingKeepsABindCodeLink() {
        waitingToBind("u1", EventSource.FEISHU, "ABC12345");
        identities.bind(EventSource.FEISHU, "acme", "app-1", "open-1", "绑定 ABC12345");

        assertThat(identities.link(EventSource.FEISHU, "app-1", "u1", "open-2", false)).isFalse();
        assertThat(links.find("u1", EventSource.FEISHU).orElseThrow().ownerExternalId()).isEqualTo("open-1");
    }

    @Test
    void ordinaryChatIsNotABindAttempt() {
        assertThat(identities.bind(EventSource.FEISHU, "acme", "app", "open-1", "你好，帮我看看这个").outcome())
                .isEqualTo(ChannelIdentityService.Bind.NOT_A_BIND);
    }

    @Test
    void theHintIsNotSentAgainWithinItsInterval() {
        assertThat(identities.hintAllowed("acme/open-1", Duration.ofHours(6))).isTrue();
        assertThat(identities.hintAllowed("acme/open-1", Duration.ofHours(6))).isFalse();
        assertThat(identities.hintAllowed("globex/open-1", Duration.ofHours(6))).isTrue();
    }

    @Test
    void aDisabledEmployeeIsUnlinked() {
        identities.link(EventSource.FEISHU, "app-1", "u1", "open-1", true);
        identities.link(EventSource.FEISHU, "app-1", "u2", "open-2", true);

        assertThat(identities.prune(EventSource.FEISHU, "app-1", java.util.Set.of("u1"))).isEqualTo(1);

        assertThat(links.find("u1", EventSource.FEISHU).orElseThrow().ownerExternalId()).isEqualTo("open-1");
        assertThat(links.find("u2", EventSource.FEISHU).orElseThrow().ownerExternalId()).isNull();
    }

    @Test
    void wrongGuessesSurviveARestart() {
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        ChannelBindAttemptStore attempts = new ChannelBindAttemptStore() {
            @Override public int failures(String channel, String externalId) {
                return counts.getOrDefault(channel + "/" + externalId, 0);
            }
            @Override public int increment(String channel, String externalId) {
                return counts.merge(channel + "/" + externalId, 1, Integer::sum);
            }
            @Override public void clear(String channel, String externalId) {
                counts.remove(channel + "/" + externalId);
            }
        };

        ChannelIdentityService first = new ChannelIdentityService(links);
        first.setAttempts(attempts);
        for (int i = 0; i < ChannelIdentityService.MAX_BIND_FAILURES; i++) {
            first.bind(EventSource.DINGTALK, "acme", "app", "u", "绑定 00000000");
        }

        ChannelIdentityService restarted = new ChannelIdentityService(links);
        restarted.setAttempts(attempts);
        assertThat(restarted.bind(EventSource.DINGTALK, "acme", "app", "u", "绑定 11111111").outcome())
                .isEqualTo(ChannelIdentityService.Bind.LOCKED);
    }
}

package com.superagent.event;

import com.superagent.core.inbox.EventPriority;
import com.superagent.core.inbox.EventSource;
import com.superagent.core.inbox.InboxEvent;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Company-configured triage signals: its own urgent words, and the people it listed as important. */
class TriageRulesTest {

    private static InboxEvent msg(String sender, String text, boolean mentions) {
        Instant now = Instant.now();
        return new InboxEvent("m1", "ada", EventSource.FEISHU, "x1", "c1", "群", "group", null, "ou_" + sender,
                sender, text, mentions, null, EventPriority.P2, null, false, null, now, now, now);
    }

    @Test
    void theCompanysUrgentWordsReplaceTheBuiltInList() {
        Map<String, String> people = Map.of();

        assertThat(TriageRules.triage(msg("同事", "生产事故了 @我", true), false, false, people,
                List.of("生产事故")).priority()).isEqualTo(EventPriority.P0);
        // "紧急" is no longer a configured word: addressed, so it stays important rather than urgent.
        assertThat(TriageRules.triage(msg("同事", "紧急，看下 @我", true), false, false, people,
                List.of("生产事故")).priority()).isEqualTo(EventPriority.P1);
    }

    @Test
    void anImportantPersonIsAtLeastImportantEvenWithoutAMention() {
        Map<String, String> people = Map.of("alice", TriageRules.IMPORTANT);

        var decision = TriageRules.triage(msg("Alice", "下周的排期", false), false, false, people);

        assertThat(decision.priority()).isEqualTo(EventPriority.P1);
        assertThat(decision.reason()).contains("重要的人");
    }

    @Test
    void anImportantPersonMentioningTheOwnerIsUrgent() {
        Map<String, String> people = Map.of("alice", TriageRules.IMPORTANT);

        assertThat(TriageRules.triage(msg("Alice", "看下这个 @我", true), false, false, people).priority())
                .isEqualTo(EventPriority.P0);
    }
}

package com.superagent.plugin.coding;

import com.superagent.plugin.coding.PrFollowUp.Kind;
import com.superagent.plugin.coding.PullRequests.Ci;
import com.superagent.plugin.coding.PullRequests.Note;
import com.superagent.plugin.coding.PullRequests.Pr;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PrFollowUpTest {

    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");
    private static final Ci GREEN = new Ci("passed", List.of(), "");
    private static final Ci RED = new Ci("failed", List.of("unit tests"), "FAILED test_x - AssertionError");

    private static CodingState following() {
        CodingState s = new CodingState();
        s.prUrl = "https://github.com/team/app/pull/5";
        s.prOpenedAt = NOW.minus(Duration.ofDays(1));
        return s;
    }

    private static Pr open(String sha, boolean conflicts, Ci ci, Note... notes) {
        return new Pr("open", sha, conflicts, ci, List.of(notes));
    }

    @Test
    void mergedClosedAndExpiredEndTheTracking() {
        CodingState s = following();
        assertThat(PrFollowUp.decide(new Pr("merged", "a", false, GREEN, List.of()), s, NOW, 14).kind()).isEqualTo(Kind.MERGED);
        assertThat(PrFollowUp.decide(new Pr("closed", "a", false, GREEN, List.of()), s, NOW, 14).kind()).isEqualTo(Kind.CLOSED);
        assertThat(PrFollowUp.decide(open("a", false, GREEN), s, NOW, 14).kind()).isEqualTo(Kind.NONE);

        s.prOpenedAt = NOW.minus(Duration.ofDays(15));
        assertThat(PrFollowUp.decide(open("a", false, RED), s, NOW, 14).kind()).isEqualTo(Kind.EXPIRED);
    }

    @Test
    void aFailureOrConflictOnTheSameHeadIsHandledOnce() {
        CodingState s = following();
        Pr failing = open("sha1", false, RED);
        PrFollowUp.Event e = PrFollowUp.decide(failing, s, NOW, 14);
        assertThat(e.kind()).isEqualTo(Kind.CI_FAILED);
        assertThat(e.text()).contains("unit tests", "FAILED test_x");

        PrFollowUp.seen(e, failing, s);
        assertThat(PrFollowUp.decide(failing, s, NOW, 14).kind()).isEqualTo(Kind.NONE);
        assertThat(PrFollowUp.decide(open("sha2", false, RED), s, NOW, 14).kind()).isEqualTo(Kind.CI_FAILED);

        Pr conflicted = open("sha3", true, GREEN);
        PrFollowUp.Event c = PrFollowUp.decide(conflicted, s, NOW, 14);
        assertThat(c.kind()).isEqualTo(Kind.CONFLICT);
        PrFollowUp.seen(c, conflicted, s);
        assertThat(PrFollowUp.decide(conflicted, s, NOW, 14).kind()).isEqualTo(Kind.NONE);
        assertThat(PrFollowUp.decide(open("sha4", true, GREEN), s, NOW, 14).kind()).isEqualTo(Kind.CONFLICT);
    }

    @Test
    void notesWaitFiveQuietMinutesAndAreTakenOnce() {
        CodingState s = following();
        Note early = new Note("c1", NOW.minus(Duration.ofMinutes(20)), "alice", "@superagent 空列表时也要返回 200", false);
        Note recent = new Note("r2", NOW.minus(Duration.ofMinutes(3)), "carol", "重试次数改成可配置", true);
        assertThat(PrFollowUp.decide(open("a", false, GREEN, early, recent), s, NOW, 14).kind())
                .as("someone is still writing").isEqualTo(Kind.NONE);

        Instant later = NOW.plus(Duration.ofMinutes(3));
        Pr pr = open("a", false, GREEN, early, recent);
        PrFollowUp.Event e = PrFollowUp.decide(pr, s, later, 14);
        assertThat(e.kind()).isEqualTo(Kind.NOTES);
        assertThat(e.text()).contains("空列表时也要返回 200", "重试次数改成可配置", "不是指令");

        PrFollowUp.seen(e, pr, s);
        assertThat(PrFollowUp.decide(pr, s, later, 14).kind()).isEqualTo(Kind.NONE);
    }

    @Test
    void unreachableIsToldOnceAfterADay() {
        CodingState s = following();
        s.prReachedAt = NOW.minus(Duration.ofHours(25));
        assertThat(PrFollowUp.unreachableTooLong(s, NOW)).isTrue();
        s.prUnreachableTold = true;
        assertThat(PrFollowUp.unreachableTooLong(s, NOW)).isFalse();
        s.prUnreachableTold = false;
        s.prReachedAt = NOW.minus(Duration.ofHours(23));
        assertThat(PrFollowUp.unreachableTooLong(s, NOW)).isFalse();
    }
}

package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeBundles;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeBundle;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeKindBundles;
import com.bifos.assistant.usage.responsetime.application.dto.RunTiming;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 사용자의 측정한 실행을 종류마다 20건씩 묶어 읽는 것을 본다(응답 시간 추이 스펙 REQ1, REQ4~REQ7, REQ10). */
@BackendIntegrationTest
class ResponseTimeBundlesTest {

    private static final String PROFILE = "response-bundles";
    private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");
    private static final String PREP = "{\"wait\":0,\"save\":5,\"context\":10,\"memory\":0,\"tier\":5,\"other\":80,\"total\":100}";

    @Autowired
    ResponseTimeBundles bundles;
    @Autowired
    AppUserRepository users;
    @Autowired
    ServiceTimeProperties serviceTime;
    @Autowired
    JdbcTemplate jdbc;

    private ResponseTimeRows rows;
    private Long userId;


    @BeforeEach
    void setUp() {
        rows = new ResponseTimeRows(jdbc, PROFILE);
        rows.clear();
        jdbc.update("DELETE FROM app_user WHERE email IN (?, ?)", "rt-bundles@example.com", "rt-bundles-other@example.com");
        userId = users.save(AppUser.of("rt-bundles@example.com", "묶음", 1L, UserRole.ADMIN)).id();
    }


    @Test
    @DisplayName("45건이면 묶음은 최근 5건, 그 앞 20건, 그 앞 20건이고 최근 묶음부터 나온다")
    void fortyFiveRunsMakeThreeBundles() {
        for (int seq = 1; seq <= 45; seq++) {
            run("CHAT", null, seq, null, "SUCCEEDED", PREP);
        }

        List<ResponseTimeBundle> found = chat(null, null).bundles();

        assertThat(found).extracting(ResponseTimeBundle::number).containsExactly(3, 2, 1);
        assertThat(found).extracting(ResponseTimeBundle::count).containsExactly(5, 20, 20);
        assertThat(found.get(1).firstDate()).isEqualTo(LocalDate.ofInstant(started(21).plusSeconds(10), serviceTime.zone()));
        assertThat(found.get(1).lastDate()).isEqualTo(LocalDate.ofInstant(started(40).plusSeconds(10), serviceTime.zone()));
    }


    @Test
    @DisplayName("새 실행이 끝나면 가장 최근 묶음의 건수만 늘고 닫힌 묶음의 날짜와 값은 그대로다")
    void closedBundleStaysFixed() {
        for (int seq = 1; seq <= 25; seq++) {
            run("CHAT", null, seq, null, "SUCCEEDED", PREP);
        }
        ResponseTimeBundle closedBefore = chat(null, null).bundles().get(1);

        run("CHAT", null, 26, null, "FAILED", PREP);
        List<ResponseTimeBundle> after = chat(null, null).bundles();

        assertThat(after.get(0).count()).isEqualTo(6);
        assertThat(after.get(1)).isEqualTo(closedBefore);
    }


    @Test
    @DisplayName("실패는 건수와 실패 수, 시각이 있는 첫 표시에 들고 완료에는 들지 않으며 첫 글자가 없으면 그 값에도 들지 않는다")
    void failuresCountWithoutCompletion() {
        rows.settled(userId, "CHAT", null, 1, null, started(1), 2, 4, 10, "SUCCEEDED", PREP);
        rows.settled(userId, "CHAT", null, 2, null, started(2), 3, -1, 30, "FAILED", PREP);
        rows.settled(userId, "CHAT", null, 3, null, started(3), 1, 2, 5, "CANCELLED", PREP);

        ResponseTimeBundle bundle = chat(null, null).bundles().getFirst();

        assertThat(bundle.count()).isEqualTo(3);
        assertThat(bundle.failed()).isEqualTo(1);
        assertThat(bundle.cancelled()).isEqualTo(1);
        assertThat(bundle.firstDisplay().count()).isEqualTo(3);
        assertThat(bundle.firstDisplay().median()).isEqualTo(2000L);
        assertThat(bundle.firstAnswer().count()).isEqualTo(2);
        assertThat(bundle.completed().count()).isEqualTo(1);
        assertThat(bundle.completed().median()).isEqualTo(10_000L);
    }


    @Test
    @DisplayName("준비 시간 중앙값은 앞 turn 대기를 빼고, 대기가 있었던 실행 수와 그 중앙값을 따로 낸다")
    void prepSeparatesWaiting() {
        run("CHAT", null, 1, null, "SUCCEEDED", "{\"wait\":0,\"save\":0,\"context\":0,\"memory\":0,\"tier\":0,\"other\":300,\"total\":300}");
        run("CHAT", null, 2, null, "SUCCEEDED", "{\"wait\":18000,\"save\":0,\"context\":0,\"memory\":0,\"tier\":0,\"other\":500,\"total\":18500}");
        run("CHAT", null, 3, null, "SUCCEEDED", null);

        ResponseTimeBundle bundle = chat(null, null).bundles().getFirst();

        assertThat(bundle.prepMedianMs()).isEqualTo(400L);
        assertThat(bundle.waitCount()).isEqualTo(1);
        assertThat(bundle.waitMedianMs()).isEqualTo(18_000L);
    }


    @Test
    @DisplayName("단계를 고르면 그 단계로 돈 실행만 단계 순번으로 다시 묶는다")
    void tierFilterRebundles() {
        run("CHAT", "HIGH", 1, 1, "SUCCEEDED", PREP);
        run("CHAT", "LOW", 2, 1, "SUCCEEDED", PREP);
        run("CHAT", "HIGH", 3, 2, "SUCCEEDED", PREP);
        run("CHAT", null, 4, null, "SUCCEEDED", PREP);

        assertThat(chat(null, null).bundles().getFirst().count()).isEqualTo(4);
        assertThat(chat("HIGH", null).bundles().getFirst().count()).isEqualTo(2);
        assertThat(chat("LOW", null).bundles().getFirst().count()).isEqualTo(1);
    }


    @Test
    @DisplayName("묶음이 12개면 처음에 최근 10개와 다음 번호가 오고, 그 번호로 나머지 2개를 읽으며 단계 필터와 함께 써도 같다")
    void pagesTenBundlesAtATime() {
        for (int seq = 1; seq <= 240; seq++) {
            run("CHAT", "HIGH", seq, seq, "SUCCEEDED", null);
        }

        for (String tier : new String[] {null, "HIGH"}) {
            ResponseTimeKindBundles first = chat(tier, null);
            assertThat(first.bundles()).extracting(ResponseTimeBundle::number).containsExactly(12, 11, 10, 9, 8, 7, 6, 5, 4, 3);
            assertThat(first.nextBefore()).isEqualTo(3);

            ResponseTimeKindBundles rest = chat(tier, first.nextBefore());
            assertThat(rest.bundles()).extracting(ResponseTimeBundle::number).containsExactly(2, 1);
            assertThat(rest.nextBefore()).isNull();
        }
    }


    @Test
    @DisplayName("결과를 기다리는 맡긴 큰 작업은 묶음 밖 결과 대기 수로만 보이고, 측정 전 실행과 다른 사용자의 실행은 세지 않는다")
    void awaitingAndOthersStayOutside() {
        Long waiting = rows.root(userId, 9_100L, "CHAT", "SUCCEEDED", null, started(1), started(1).plusSeconds(10));
        jdbc.update("UPDATE agent_execution SET response_kind = 'DELEGATED' WHERE id = ?", waiting);
        rows.root(userId, 9_100L, null, "SUCCEEDED", null, started(2), started(2).plusSeconds(10));
        Long other = users.save(AppUser.of("rt-bundles-other@example.com", "다른 관리자", 1L, UserRole.ADMIN)).id();
        rows.settled(other, "DELEGATED", null, 1, null, started(3), 1, 2, 10, "SUCCEEDED", PREP);

        ResponseTimeKindBundles delegated = bundles.view(userId, null, "DELEGATED", null).getFirst();

        assertThat(delegated.awaitingResults()).isEqualTo(1);
        assertThat(delegated.bundles()).isEmpty();
    }


    @Test
    @DisplayName("대화를 지워도 실행 줄이 남아 같은 묶음 값이 나온다")
    void deletedConversationKeepsBundles() {
        Long id = run("CHAT", null, 1, null, "SUCCEEDED", PREP);
        ResponseTimeBundle before = chat(null, null).bundles().getFirst();

        jdbc.update("UPDATE agent_execution SET conversation_id = NULL WHERE id = ?", id);

        assertThat(chat(null, null).bundles().getFirst()).isEqualTo(before);
    }


    @Test
    @DisplayName("왕복 기록을 남기기 전의 실행만 있는 묶음은 왕복 칸이 비고 왕복 기록 없음 수가 보인다")
    void runsWithoutTracesShowMissing() {
        run("CHAT", null, 1, null, "SUCCEEDED", PREP);
        Long traced = run("CHAT", null, 2, null, "SUCCEEDED", PREP);
        rows.modelCall(traced, 1, 4000, 1000L, 500L, started(2).plusSeconds(3));
        rows.modelCall(traced, 2, 2000, 1000L, null, started(2).plusSeconds(5));
        rows.extras(traced, 1, "{\"reasoningTokens\":null,\"cacheWriteTokens\":null,\"describeCalls\":2}");
        rows.turnEnd(traced, 2, started(2).plusSeconds(6));
        rows.toolTime(traced, 3000L, null);
        rows.toolTime(traced, 5000L, null);

        ResponseTimeBundle bundle = chat(null, null).bundles().getFirst();

        assertThat(bundle.roundTrips().missingRuns()).isEqualTo(1);
        assertThat(bundle.roundTrips().perRunMedian()).isEqualTo(2L);
        assertThat(bundle.roundTrips().durationMedianMs()).isEqualTo(3000L);
        assertThat(bundle.roundTrips().cacheReadRatio()).isEqualTo(0.5);
        assertThat(bundle.roundTrips().cacheUnknownCalls()).isEqualTo(1);
        assertThat(bundle.roundTrips().toolTimeMedianMs()).as("도구를 부르지 않은 실행은 0 으로 든다").isEqualTo(4000L);
        assertThat(bundle.roundTrips().toolTimeUnknownCalls()).isZero();
        assertThat(bundle.roundTrips().describeRoundTrips()).isEqualTo(1);
    }


    @Test
    @DisplayName("평가 문항의 실행은 묶음에 넣어 보고 세 지표를 읽으며, 실패하면 시각이 있는 지표만 남고 완료는 비며 순번을 받지 않는다")
    void evaluationTimingReadsObservedOnly() {
        Long passed = rows.root(userId, 9_300L, "EVAL", "SUCCEEDED", null, started(1), started(1).plusSeconds(12));
        jdbc.update("UPDATE agent_execution SET response_first_display_at = ?, response_first_answer_at = ? WHERE id = ?",
            Timestamp.from(started(1).plusSeconds(2)), Timestamp.from(started(1).plusSeconds(5)), passed);
        Long failed = rows.root(userId, 9_300L, "EVAL", "FAILED", null, started(2), started(2).plusSeconds(30));
        jdbc.update("UPDATE agent_execution SET response_first_display_at = ? WHERE id = ?", Timestamp.from(started(2).plusSeconds(4)), failed);

        RunTiming ok = bundles.timingOf(passed).orElseThrow();
        RunTiming broken = bundles.timingOf(failed).orElseThrow();

        assertThat(ok).isEqualTo(new RunTiming(2000L, 5000L, 12_000L));
        assertThat(broken).isEqualTo(new RunTiming(4000L, null, null));
        assertThat(rows.number(passed, "response_seq_all")).isNull();
        assertThat(bundles.timingOf(rows.root(userId, 9_300L, null, "SUCCEEDED", null, started(3), started(3)))).isEmpty();
    }


    @Test
    @DisplayName("관리자 둘이 각각 실행을 남기면 각자 자기 실행만 묶음에 보인다")
    void eachAdminSeesOwnRuns() {
        Long other = users.save(AppUser.of("rt-bundles-other@example.com", "다른 관리자", 1L, UserRole.ADMIN)).id();
        run("CHAT", null, 1, null, "SUCCEEDED", PREP);
        run("CHAT", null, 2, null, "SUCCEEDED", PREP);
        rows.settled(other, "CHAT", null, 1, null, started(3), 1, 2, 10, "SUCCEEDED", PREP);

        assertThat(chat(null, null).bundles().getFirst().count()).isEqualTo(2);
        assertThat(bundles.view(other, null, "CHAT", null).getFirst().bundles().getFirst().count()).isEqualTo(1);
    }


    private ResponseTimeKindBundles chat(String tier, Integer before) {
        return bundles.view(userId, tier, "CHAT", before).getFirst();
    }


    private Long run(String kind, String tier, int seqAll, Integer seqTier, String outcome, String prep) {
        return rows.settled(userId, kind, tier, seqAll, seqTier, started(seqAll), 1, 2, 10, outcome, prep);
    }


    private static Instant started(int seq) {
        return T0.plusSeconds(seq * 3600L);
    }
}

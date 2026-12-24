package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.responsetime.application.ExecutionResponseTimes;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeRecorder;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime.Call;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime.Session;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime.ToolTime;
import com.bifos.assistant.usage.responsetime.domain.SentInstructions;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 관리자 실행 상세가 읽는 준비 시간 칸과 session 별 왕복, 주인 경계와 빈 경우를 본다(응답 시간 추이 스펙 REQ12, REQ13). */
@BackendIntegrationTest
class ExecutionResponseTimesTest {

    private static final String PROFILE = "response-detail";

    @Autowired
    ExecutionResponseTimes responseTimes;
    @Autowired
    ResponseTimeRecorder recorder;
    @Autowired
    AppUserRepository users;
    @Autowired
    JdbcTemplate jdbc;

    private ResponseTimeRows rows;
    private Long userId;
    private Long otherId;
    private Instant base;


    @BeforeEach
    void setUp() {
        rows = new ResponseTimeRows(jdbc, PROFILE);
        rows.clear();
        jdbc.update("DELETE FROM app_user WHERE email IN (?, ?)", "rt-detail@example.com", "rt-detail-other@example.com");
        userId = users.save(AppUser.of("rt-detail@example.com", "상세", 1L, UserRole.ADMIN)).id();
        otherId = users.save(AppUser.of("rt-detail-other@example.com", "다른 사람", 1L, UserRole.ADMIN)).id();
        base = Instant.now().minusSeconds(600);
    }


    @Test
    @DisplayName("도구를 세 번 부른 turn 은 준비 칸 일곱 개와 루트 session 의 왕복 네 줄이 완전하게 나온다")
    void readsPrepAndFourCalls() {
        Long id = rows.root(userId, 9_200L, "CHAT", "SUCCEEDED", "HIGH", base, base.plusSeconds(30));
        rows.prep(id, "{\"wait\":0,\"save\":12,\"context\":30,\"memory\":40,\"tier\":5,\"other\":13,\"total\":100}");
        for (int seq = 1; seq <= 4; seq++) {
            rows.modelCall(id, seq, 1000L * seq, 200L, seq == 1 ? 0L : 150L, base.plusSeconds(seq));
        }
        rows.turnEnd(id, 4, base.plusSeconds(5));

        ExecutionResponseTime view = responseTimes.of(userId, id);

        assertThat(view.measured()).isTrue();
        assertThat(view.preparation()).isEqualTo(new ExecutionResponseTime.PrepTimes(0, null, 12, 30, 40, 5, 13, 100));
        assertThat(view.sessions()).hasSize(1);
        Session root = view.sessions().getFirst();
        assertThat(root.child()).isFalse();
        assertThat(root.complete()).isTrue();
        assertThat(root.expectedCalls()).isEqualTo(4);
        assertThat(root.calls()).extracting(Call::sequence).containsExactly(1, 2, 3, 4);
        assertThat(root.calls()).extracting(Call::turn).containsOnly(1);
        assertThat(root.calls().getFirst().cacheReadTokens()).isZero();
    }


    @Test
    @DisplayName("다른 사용자의 실행과 없는 실행은 같은 EXECUTION_NOT_FOUND 로 숨긴다")
    void hidesOthersRun() {
        Long id = rows.root(otherId, 9_201L, "CHAT", "SUCCEEDED", "HIGH", base, base.plusSeconds(30));

        assertThatThrownBy(() -> responseTimes.of(userId, id))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.EXECUTION_NOT_FOUND));
        assertThatThrownBy(() -> responseTimes.of(userId, 987_654_321L))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.EXECUTION_NOT_FOUND));
    }


    @Test
    @DisplayName("측정 칸이 빈 옛 실행은 측정하지 않음과 빈 준비, 빈 왕복으로 온다")
    void legacyRunIsEmpty() {
        Long parent = rows.root(userId, 9_202L, "CHAT", "SUCCEEDED", "HIGH", base, base.plusSeconds(30));
        Long legacy = rows.delegatedChild(userId, parent, "SUCCEEDED", base.plusSeconds(20));

        ExecutionResponseTime view = responseTimes.of(userId, legacy);

        assertThat(view.measured()).isFalse();
        assertThat(view.preparation()).isNull();
        assertThat(view.sessions()).isEmpty();
        assertThat(view.tools()).isEqualTo(new ToolTime(0, 0));
        assertThat(view.instructions()).isNull();
    }


    @Test
    @DisplayName("대화 요약 시간, 도구 시간의 합, 왕복마다의 추론과 캐시 쓰기 토큰, 보낸 지침의 절별 글자 수가 함께 나온다")
    void readsAddedMeasurements() {
        Long id = rows.root(userId, 9_205L, "CHAT", "SUCCEEDED", "HIGH", base, base.plusSeconds(30));
        rows.prep(id, "{\"wait\":0,\"summary\":70,\"save\":0,\"context\":0,\"memory\":0,\"tier\":0,\"other\":30,\"total\":100}");
        rows.modelCall(id, 1, 1000, 200L, 0L, base.plusSeconds(1));
        rows.extras(id, 1, "{\"reasoningTokens\":64,\"cacheWriteTokens\":0,\"describeCalls\":2}");
        rows.modelCall(id, 2, 1000, 200L, 0L, base.plusSeconds(2));
        rows.toolTime(id, 1500L, null);
        rows.toolTime(id, 2500L, "tool_error");
        rows.toolTime(id, null, null);
        rows.toolTime(id, 9000L, "policy_blocked");
        SentInstructions sent = SentInstructions.of("# 첫 절\n\n글", Map.of("# 첫 절", "FIRST"));
        recorder.instructions(id, sent);
        recorder.instructions(id, SentInstructions.of("다른 글", Map.of()));

        ExecutionResponseTime view = responseTimes.of(userId, id);

        assertThat(view.preparation().summaryMs()).isEqualTo(70L);
        assertThat(view.tools()).isEqualTo(new ToolTime(4000, 1));
        List<Call> calls = view.sessions().getFirst().calls();
        assertThat(calls).extracting(Call::reasoningTokens).containsExactly(64L, null);
        assertThat(calls).extracting(Call::cacheWriteTokens).containsExactly(0L, null);
        assertThat(calls).extracting(Call::describeCalls).containsExactly(2, null);
        assertThat(view.instructions()).as("한 번 적은 값은 덮지 않는다").isEqualTo(sent);
    }


    @Test
    @DisplayName("끝 보고가 없는 session 은 받은 왕복을 보이되 불완전이고, 캐시 미보고는 null 로 0 과 구별된다")
    void incompleteSessionKeepsCalls() {
        Long id = rows.root(userId, 9_203L, "CHAT", "SUCCEEDED", "HIGH", base, base.plusSeconds(30));
        rows.modelCall(id, 1, 800, 200L, null, base.plusSeconds(1));
        rows.modelCall(id, 2, 900, 200L, 0L, base.plusSeconds(2));

        Session root = responseTimes.of(userId, id).sessions().getFirst();

        assertThat(root.complete()).isFalse();
        assertThat(root.expectedCalls()).isNull();
        assertThat(root.calls()).extracting(Call::cacheReadTokens).containsExactly(null, 0L);
    }


    @Test
    @DisplayName("Hermes 하위 에이전트 session 은 루트 뒤에 따로 오고 turn 번호는 session 안에서 끝난 시각 순으로 처음 나온 순서다")
    void childSessionsComeAfterRoot() {
        Long id = rows.root(userId, 9_204L, "CHAT", "SUCCEEDED", "HIGH", base, base.plusSeconds(30));
        rows.sessionCall(id, "child-a", true, "c-turn", 1, 50L, base.plusSeconds(1));
        rows.sessionCall(id, "fos-root", false, "r-turn-1", 1, 60L, base.plusSeconds(2));
        rows.sessionCall(id, "fos-root", false, "r-turn-2", 1, 70L, base.plusSeconds(3));

        ExecutionResponseTime view = responseTimes.of(userId, id);

        assertThat(view.sessions()).extracting(Session::sessionId).containsExactly("fos-root", "child-a");
        assertThat(view.sessions()).extracting(Session::child).containsExactly(false, true);
        assertThat(view.sessions().getFirst().calls()).extracting(Call::turn).containsExactly(1, 2);
        assertThat(view.preparation()).isNull();
    }
}

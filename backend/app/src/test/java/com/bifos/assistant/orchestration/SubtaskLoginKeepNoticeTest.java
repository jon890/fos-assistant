package com.bifos.assistant.orchestration;

import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.SUCCEEDED;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

/**
 * 하위 작업 안에서 켠 로그인 유지를 그 일의 결과를 전하는 답 끝에 한 번 알리는지 본다(login-keep 설계 「답 끝 안내 줄」). 결과를 전하는 turn 과 맡긴 답이
 * 결과를 바로 받아 간 길을 모두 본다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation-wake.enabled=true", "assistant.delegation.delegate-wait-max=10s"})
class SubtaskLoginKeepNoticeTest extends SubtaskTestSupport {

    private static final String DELEGATE = "지금 맡긴다";
    private static final String COUPANG_LINE = "쿠팡 (coupang.com) 로그인 상태 유지를 켜 두었어요";
    private static final String KAKAO_LINE = "카카오 (kakao.com) 로그인 상태 유지를 켜 두었어요";

    @Autowired
    ModelTraceWriter keptRecords;

    @Autowired
    DelegationWaiter waiter;

    @Autowired
    ResultDeliveryRepository deliveries;

    /** 표지마다 시도 순서대로 유지를 켤 사이트다. 마지막이 아닌 시도는 실패로 끝난다. */
    private final Map<String, List<String>> sitesByAttempt = new ConcurrentHashMap<>();


    @Test
    @DisplayName("다시 시도한 하위 작업은 실패한 앞 시도와 성공한 시도에서 켠 사이트를 모두 결과 답 끝에 사이트마다 한 줄로 알린다")
    void notifiesSitesOfEveryAttempt() {
        AgentExecution origin = originTurn();
        keepOnAttempts("[다시 하는 조회]", "coupang.com", "kakao.com");

        Long work = create(origin, step("[다시 하는 조회]"));

        eventually(() -> delivered(work), "결과 답이 전해진다");
        assertThat(row(work, 0).status()).isEqualTo(SUCCEEDED);
        assertThat(resultAnswer(work)).isEqualTo("결과 답\n\n" + COUPANG_LINE + "\n" + KAKAO_LINE);
        assertThat(answerOf(origin.id())).as("맡긴 답").doesNotContain("로그인 상태 유지");
        assertThat(notices()).containsExactly("keep:coupang.com", "keep:kakao.com");
    }


    @Test
    @DisplayName("하위 작업 여럿이 켠 사이트를 결과 답 하나에 모으고, 두 하위 작업이 같은 사이트를 켜도 한 줄이다")
    void collectsSitesAcrossSubtasks() {
        AgentExecution origin = originTurn();
        keepOnAttempts("[첫 조회]", "coupang.com");
        keepOnAttempts("[둘째 조회]", "coupang.com");
        keepOnAttempts("[셋째 조회]", "kakao.com");

        Long work = create(origin, step("[첫 조회]"), step("[둘째 조회]", 0), step("[셋째 조회]", 1));

        eventually(() -> delivered(work), "결과 답이 전해진다");
        assertThat(resultAnswer(work)).isEqualTo("결과 답\n\n" + COUPANG_LINE + "\n" + KAKAO_LINE);
    }


    @Test
    @DisplayName("맡긴 답이 결과를 바로 받아 가면 다시 시도한 하위 작업이 켠 사이트까지 그 답 끝에 알리고, 결과 답은 따로 열리지 않는다")
    void notifiesInAnswerThatReceivedResult() {
        keepOnAttempts("[바로 받는 조회]", "coupang.com", "kakao.com");
        AtomicReference<WorkWait> waited = new AtomicReference<>();

        ChatTurn turn = delegateAndWait(waited, "[바로 받는 조회]");

        assertThat(waited.get().delivered()).as("맡긴 답이 결과를 받아 갔다").isTrue();
        assertThat(answerOf(turn.executionId())).isEqualTo("바로 정리한 답\n\n" + COUPANG_LINE + "\n" + KAKAO_LINE);
        assertThat(notices()).containsExactly("keep:coupang.com", "keep:kakao.com");
        assertThat(stub().received()).noneMatch(command -> command.input().contains(RESULT_ANSWER));
    }


    @Test
    @DisplayName("결과 답에서 알린 사이트는 뒤의 일이 다시 켜도 결과 답과 바로 받아 간 답 어느 쪽에도 두 번 붙지 않는다")
    void doesNotNotifyTwice() {
        AgentExecution origin = originTurn();
        keepOnAttempts("[처음 켠 일]", "coupang.com");
        Long first = create(origin, step("[처음 켠 일]"));
        eventually(() -> delivered(first), "첫 결과 답이 전해진다");
        assertThat(resultAnswer(first)).isEqualTo("결과 답\n\n" + COUPANG_LINE);

        keepOnAttempts("[다시 켠 일]", "coupang.com");
        Long second = create(origin, step("[다시 켠 일]"));
        eventually(() -> delivered(second), "둘째 결과 답이 전해진다");
        assertThat(resultAnswer(second)).isEqualTo("결과 답");

        keepOnAttempts("[바로 받는 일]", "coupang.com");
        ChatTurn direct = delegateAndWait(new AtomicReference<>(), "[바로 받는 일]");
        assertThat(answerOf(direct.executionId())).isEqualTo("바로 정리한 답");
        assertThat(notices()).containsExactly("keep:coupang.com");
    }


    @Test
    @DisplayName("같은 대화의 다른 일이 켠 사이트는 먼저 끝난 일의 결과 답이 아니라 그 일의 결과 답에 붙는다")
    void keepsOtherWorkOutOfAnswer() {
        AgentExecution origin = originTurn();
        String mark = held("[아직 도는 일]");
        Long running = create(origin, step(mark));
        eventually(() -> submitted(mark), "도는 일이 시작한다");
        keptRecords.kept(dad.id(), row(running, 0).currentExecutionId(), List.of("kakao.com"));
        keepOnAttempts("[먼저 끝난 일]", "coupang.com");

        Long done = create(origin, step("[먼저 끝난 일]"));

        eventually(() -> delivered(done), "먼저 끝난 일의 결과 답이 전해진다");
        assertThat(resultAnswer(done)).isEqualTo("결과 답\n\n" + COUPANG_LINE);
        release(mark);
        eventually(() -> delivered(running), "남은 일의 결과 답이 전해진다");
        assertThat(resultAnswer(running)).isEqualTo("결과 답\n\n" + KAKAO_LINE);
    }


    /** 그 표지의 하위 작업이 시도마다 차례로 그 사이트의 유지를 켜게 한다. 마지막 시도만 성공한다. */
    private void keepOnAttempts(String mark, String... sites) {
        sitesByAttempt.put(mark, List.of(sites));
    }


    /** 유지를 켤 하위 작업은 시도마다 그 실행에 유지를 적고 답한다. 나머지는 {@link #answerByMarks} 처럼 문이 열리면 답한다. */
    @BeforeEach
    void answerWithKeptSites() {
        Map<String, Integer> tries = new ConcurrentHashMap<>();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "결과 답");
            }
            String instruction = instructionOf(command.input());
            for (Map.Entry<String, List<String>> entry : sitesByAttempt.entrySet()) {
                if (instruction.contains(entry.getKey() + " 를 한다")) {
                    int attempt = tries.merge(entry.getKey(), 1, Integer::sum);
                    Long executionId = latestExecution().id();
                    keptRecords.kept(dad.id(), executionId, List.of(entry.getValue().get(attempt - 1)));
                    boolean last = attempt == entry.getValue().size();
                    return result(command.sessionId(), last ? "completed" : "failed", entry.getKey() + " 결과");
                }
            }
            if (instruction.contains(DELEGATE)) {
                return result(command.sessionId(), "completed", "바로 정리한 답");
            }
            for (var gate : gates.entrySet()) {
                if (instruction.contains(gate.getKey())) {
                    await(gate.getValue());
                }
            }
            return result(command.sessionId(), "completed", "다른 답");
        });
    }


    /** 사람 turn 이 도는 동안 일을 맡기고 그 도구 호출 안에서 결과를 바로 받아 간다. */
    private ChatTurn delegateAndWait(AtomicReference<WorkWait> waited, String mark) {
        stub().beforeAwait(() -> {
            // 맡은 실행도 같은 대역을 기다리므로 맡기기 전에 되돌린다
            stub().beforeAwait(() -> {
            });
            AgentExecution origin = latestExecution();
            waited.set(waiter.awaitWork(origin, create(origin, step(mark))));
        });
        return chat.send(dad, null, DELEGATE, CHIEF);
    }


    /** 방금 제출한 실행이다. 이 검사는 한 번에 하나씩 시작한다. */
    private AgentExecution latestExecution() {
        return executions.findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 1)).getFirst();
    }


    private boolean delivered(Long workId) {
        return deliveries.findAll().stream()
            .anyMatch(delivery -> workId.equals(delivery.workId()) && delivery.status() == DeliveryStatus.DELIVERED);
    }


    private String resultAnswer(Long workId) {
        return answerOf(deliveries.findAll().stream().filter(delivery -> workId.equals(delivery.workId()))
            .findFirst().orElseThrow().lastAttemptExecutionId());
    }


    private String answerOf(Long executionId) {
        return messages.findAll().stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT && executionId.equals(message.executionId()))
            .map(ChatMessage::content)
            .findFirst()
            .orElseThrow();
    }


    private List<String> notices() {
        return jdbc.queryForList("SELECT CONCAT(LOWER(kind), ':', site) FROM user_site_notice WHERE user_id = ? ORDER BY kind, site", String.class, dad.id());
    }
}

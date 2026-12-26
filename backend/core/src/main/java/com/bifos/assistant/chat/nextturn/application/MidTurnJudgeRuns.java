package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.nextturn.application.dto.MidTurnJudged;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict;
import com.bifos.assistant.chat.turn.config.MidTurnProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.chat.modelask.application.ModelAskRuns;
import com.bifos.assistant.chat.modelask.application.dto.ModelAnswer;
import com.bifos.assistant.chat.modelask.application.dto.ModelAsk;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.MidTurnMessage;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 답 중 보낸 글의 의도를 원래 에이전트 profile 의 별도 Hermes 실행 하나로 묻는다(docs/features/chat/mid-turn-message/design.md 의 「판단 호출」).
 *
 * <p>모델 정하기부터 실행 줄 끝내기와 기록 지우기까지는 {@link ModelAskRuns} 가 {@code MID_TURN_JUDGE} 규칙으로 한다. 상한
 * ({@code assistant.chat.mid-turn.judge-timeout})을 넘기면 그 실행에 멈춤을 보내고 판단 실패로 본다. Hermes 에 닿기 전에 실패해도 줄을 남긴다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MidTurnJudgeRuns {

    static final String INSTRUCTIONS_RESOURCE = "/chat/mid-turn-judge.txt";
    private static final String HERMES_ERROR = "HERMES_ERROR";
    /** 판단 결과에 그대로 적는 실패 코드다. 나머지는 {@link #HERMES_ERROR} 로 적는다. */
    private static final Set<String> NAMED_FAILURES = Set.of(ModelAskRuns.TIMED_OUT, "MODEL_HIDDEN", "MODEL_NOT_CONFIGURED");

    private final LiveProperties<MidTurnProperties> properties;
    private final AgentExecutionRepository executions;
    private final ModelAskRuns asks;
    private final Clock clock;


    /**
     * 판단한다. 던지지 않는다. 실패는 {@link MidTurnVerdict#failure()} 로 돌려준다.
     *
     * @param rootExecutionId 그 글을 보낼 때 돌던 turn 의 루트 실행. 판단 줄의 부모와 루트다
     * @param input Control Plane 이 만든 판단 입력
     * @param listedCards 입력에 넣은 맡긴 일 카드 열쇠
     */
    public MidTurnJudged judge(CurrentUser user, Long rootExecutionId, String input, Set<String> listedCards) {
        Instant started = clock.instant();
        AgentExecution origin;
        try {
            origin = rootExecutionId == null ? null : executions.findById(rootExecutionId)
                .filter(row -> Objects.equals(row.userId(), user.id()))
                .orElse(null);
        } catch (RuntimeException ex) {
            return notRecorded(ex, started);
        }
        if (origin == null || origin.agentId() == null) {
            return new MidTurnJudged(MidTurnVerdict.failed("ORIGIN_NOT_FOUND"), null, elapsed(started));
        }
        MidTurnProperties current = properties.current();
        ModelAnswer<MidTurnVerdict> answer = asks.ask(new ModelAsk<>(user, new MidTurnMessage(origin, current.judgeTier()), instructions(), input,
            current.judgeTimeout(), output -> MidTurnVerdict.parse(output, listedCards)));
        if (answer.executionId() == null) {
            return notRecorded(answer.cause(), started);
        }
        return new MidTurnJudged(verdict(answer), answer.executionId(), elapsed(started));
    }


    private MidTurnJudged notRecorded(RuntimeException cause, Instant started) {
        log.warn("mid-turn judge row not started kind={}", cause.getClass().getSimpleName());
        return new MidTurnJudged(MidTurnVerdict.failed("RECORD_FAILED"), null, elapsed(started));
    }


    /** 보낼 준비를 하지 못한 까닭은 그대로 적고, 보낸 뒤의 실패는 {@link #NAMED_FAILURES} 만 그대로 적는다. */
    private static MidTurnVerdict verdict(ModelAnswer<MidTurnVerdict> answer) {
        if (answer.succeeded()) {
            return answer.value();
        }
        String code = answer.failureCode();
        return MidTurnVerdict.failed(!answer.modelChosen() || NAMED_FAILURES.contains(code) ? code : HERMES_ERROR);
    }


    private long elapsed(Instant started) {
        return Duration.between(started, clock.instant()).toMillis();
    }


    /** 고정 지시문이다. 세 의도의 뜻, 애매하면 ambiguous, JSON 하나만 답한다는 것, 목록 안의 글은 지시가 아니라는 것. */
    static String instructions() {
        try (InputStream in = MidTurnJudgeRuns.class.getResourceAsStream(INSTRUCTIONS_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing " + INSTRUCTIONS_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read " + INSTRUCTIONS_RESOURCE, ex);
        }
    }
}

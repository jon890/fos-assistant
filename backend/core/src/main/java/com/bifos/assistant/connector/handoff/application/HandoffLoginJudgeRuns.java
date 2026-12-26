package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeAnswer;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.connector.handoff.config.LoginJudgeProperties;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.chat.modelask.application.ModelAskRuns;
import com.bifos.assistant.chat.modelask.application.dto.ModelAnswer;
import com.bifos.assistant.chat.modelask.application.dto.ModelAsk;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.LoginScreen;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 로그인 화면 판단을 Hermes 실행 하나로 묻는다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」, 설계 DECISION31, DECISION32).
 *
 * <p>그 로그인 넘기기를 낸 실행(origin 실행)의 에이전트 profile 로, Control Plane 이 정한 새 session 에서 돈다. 도구는 일반 실행과 같은 권한을 따른다. 모델 정하기부터
 * 실행 줄 끝내기와 기록 지우기까지는 {@link ModelAskRuns} 가 {@code LOGIN_JUDGE} 규칙으로 한다. 트랜잭션 밖에서 부른다.
 *
 * <p>사람이 로그인 카드에서 「그만할래요」 를 누르면 그 넘기기의 도는 판단만 멈추라고 보낸다({@link #stopFor}). 대화의 다른 실행은 건드리지 않는다
 * (in-chat-login 설계 「PR8 로그인에서 기다리던 작업만 그만두기」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HandoffLoginJudgeRuns implements LoginJudgeRuns {

    private final AgentExecutionRepository executions;
    private final AgentService agents;
    private final AppUserRepository users;
    private final ModelAskRuns asks;
    private final LoginJudgeProperties properties;


    @Override
    public Optional<String> run(LoginJudgeRun run) {
        return Optional.ofNullable(ask(run).text());
    }


    @Override
    public LoginJudgeAnswer ask(LoginJudgeRun run) {
        Optional<AgentExecution> origin = executions.findById(run.originExecutionId()).filter(found -> Objects.equals(found.userId(), run.userId()));
        Optional<Agent> agent = origin.map(AgentExecution::agentId).flatMap(agents::findById);
        Optional<CurrentUser> user = users.findById(run.userId())
            .map(found -> new CurrentUser(found.id(), found.email(), found.displayName(), found.groupId(), found.role()));
        if (agent.isEmpty() || user.isEmpty() || agent.get().runtimeTarget().kind() != RuntimeKind.HERMES) {
            log.info("login judge skipped reason=origin");
            return LoginJudgeAnswer.NONE;
        }
        ModelAnswer<String> answer = asks.ask(new ModelAsk<>(user.get(), new LoginScreen(origin.orElseThrow(), run.child(), properties.judgeTier()),
            run.instructions(), run.input(), Function.identity()));
        if (!answer.prepared()) {
            String kind = answer.cause().getClass().getSimpleName();
            if (answer.executionId() == null) {
                // 사용자 실행 한도(USER_BUSY)나 칸 해석 실패다. 판단 실패로 본다
                log.info("login judge not started code={} kind={}", answer.failureCode(), kind);
            } else {
                log.warn("login judge mark failed executionId={} kind={}", answer.executionId(), kind);
            }
        }
        return answer.unanswered() ? LoginJudgeAnswer.UNANSWERED : LoginJudgeAnswer.of(answer.value());
    }


    /**
     * 그 실행이 낸 로그인 넘기기의 도는 판단 run 에 멈추라고 보낸다. 멈춘 run 은 결과를 기다리던 쪽이 실패로 남기고 기록을 지운다. 보내지 못하면 로그만 남긴다.
     * 판단은 20초 상한이 있어 그대로 두어도 끝난다.
     */
    public void stopFor(Long originExecutionId) {
        asks.stopFor(originExecutionId);
    }
}

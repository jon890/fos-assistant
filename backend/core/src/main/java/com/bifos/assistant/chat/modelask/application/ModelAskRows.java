package com.bifos.assistant.chat.modelask.application;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelask.application.dto.ModelAsk;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.Detached;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.EvaluationAnswer;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.LoginScreen;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.MidTurnMessage;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.RoomDayEnd;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.StarterScreen;
import com.bifos.assistant.chat.modelask.application.dto.OpenedAsk;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.domain.ModelResolutionFailure;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.MidTurnJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 모델에게 한 번 묻는 실행의 모델을 정하고 실행 줄을 만든다. 모두 에이전트 잠금 안에서 하므로 그 사이 개인 구독 토큰 사본을 지우거나 실행 공간을 옮기지
 * 못한다.
 */
@Component
@RequiredArgsConstructor
class ModelAskRows {

    private static final String LOGIN_SESSION_PREFIX = "login-judge-";

    private final AgentProfileChanges profileChanges;
    private final ModelTierService modelTiers;
    private final ModelExecutionStart modelExecutionStart;
    /** 실행 기록은 로그인 판단과 답 중 글 판단을 거쳐 이 빈으로 돌아오는 순환이 있어 부를 때 꺼낸다. */
    private final ObjectProvider<ExecutionRecorder> recorders;
    private final MidTurnJudgeExecutions midTurnRows;
    private final LoginJudgeExecutions loginMarks;


    /** 모델을 정하고 실행 줄을 만든다. 줄을 만들지 못하면 던진다. */
    OpenedAsk open(ModelAsk<?> ask) {
        return switch (ask.origin()) {
            case LoginScreen login -> login(ask.user(), login);
            case MidTurnMessage message -> midTurn(ask.user(), message);
            case Detached detached -> detached(ask.user(), detached);
        };
    }


    /** 모델을 정하지 못하면 줄을 남기지 않는다. 보내기 전에 판단 표시를 커밋해 기록을 정리할 수 있게 한다. */
    private OpenedAsk login(CurrentUser user, LoginScreen login) {
        OpenedAsk opened = profileChanges.locked(login.execution().agentId(), current -> {
            if (!current.isReadableBy(user.id()) || !current.enabled() || current.runtimeTarget().kind() != RuntimeKind.HERMES) {
                throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no runnable agent for judgment");
            }
            ResolvedModelTier resolved = modelTiers.judgeChoice(user, current, login.execution().provider(), login.tier());
            AgentExecution execution = recorders.getObject().startJudgment(user, current, resolved.choice(), resolved.tier(),
                LOGIN_SESSION_PREFIX + UUID.randomUUID(), login.child() ? ExecutionAdmission.CHILD : ExecutionAdmission.BACKGROUND, login.execution(),
                resolved.quotaScope(false));
            return new OpenedAsk(current, new StartedModelExecution<>(resolved, execution), execution.hermesSessionId(), null, null);
        });
        try {
            loginMarks.markJudge(opened.execution().id());
            return opened;
        } catch (RuntimeException ex) {
            // 판단 표시가 없으면 session 정리 대상에서 빠진다. 보내지 않는다
            return new OpenedAsk(opened.agent(), opened.started(), null, "LOGIN_JUDGE_MARK_FAILED", ex);
        }
    }


    /** 모델을 정하지 못해도 줄을 남긴다. 읽을 권한이 사라졌으면 남기지 않는다. */
    private OpenedAsk midTurn(CurrentUser user, MidTurnMessage message) {
        return profileChanges.locked(message.root().agentId(), current -> {
            if (!current.isReadableBy(user.id())) {
                throw new IllegalStateException("origin agent is not readable");
            }
            String failure = null;
            RuntimeException cause = null;
            ResolvedModelTier resolved = new ResolvedModelTier(ModelChoice.defaults(), null);
            try {
                if (!current.enabled() || current.runtimeTarget().kind() != RuntimeKind.HERMES) {
                    failure = "PROFILE_NOT_READY";
                } else {
                    resolved = modelTiers.judgeChoice(user, current, message.root().provider(), message.tier().get());
                }
            } catch (RuntimeException ex) {
                failure = ex instanceof ApiException api ? api.code().name() : "MODEL_CHOICE_FAILED";
                cause = ex;
            }
            String session = failure == null ? MidTurnJudgeExecutions.SESSION_PREFIX + UUID.randomUUID() : null;
            AgentExecution execution = midTurnRows.start(user, current, resolved.choice(), resolved.tier(), session, message.root().id(),
                failure == null ? resolved.quotaScope(false) : null);
            return new OpenedAsk(current, new StartedModelExecution<>(resolved, execution), execution.hermesSessionId(), failure, cause);
        });
    }


    /** 대화 밖 실행이다. 모델을 정하지 못해도 모델을 비운 줄을 남긴다. */
    private OpenedAsk detached(CurrentUser user, Detached origin) {
        String session = switch (origin) {
            case RoomDayEnd room -> room.conversation().hermesSessionId();
            case StarterScreen ignored -> null;
            case EvaluationAnswer evaluation -> evaluation.session();
        };
        try {
            StartedModelExecution<AgentExecution> started = modelExecutionStart.start(user, origin.agent(),
                current -> chosen(user, origin, current),
                (current, resolved) -> begin(user, origin, current, resolved, scopeOf(origin, resolved)));
            return new OpenedAsk(origin.agent(), started, session, null, null);
        } catch (ModelResolutionFailure failure) {
            ResolvedModelTier none = new ResolvedModelTier(ModelChoice.defaults(), null);
            AgentExecution execution = begin(user, origin, origin.agent(), none, null);
            RuntimeException cause = failure.failure();
            String code = cause instanceof ApiException api ? api.code().name() : origin.kind().errorCode();
            return new OpenedAsk(origin.agent(), new StartedModelExecution<>(none, execution), session, code, cause);
        }
    }


    /** 요약은 그 대화의 모델로, 나머지는 사용자 기본 범주와 칸, 그룹 기본 칸 차례로 돈다. */
    private ResolvedModelTier chosen(CurrentUser user, Detached origin, Agent current) {
        return origin instanceof RoomDayEnd room
            ? modelTiers.resolveAutomatic(user, room.conversation(), current, null)
            : modelTiers.ownerDetachedChoice(user, current);
    }


    private static QuotaScope scopeOf(Detached origin, ResolvedModelTier resolved) {
        return switch (origin) {
            case RoomDayEnd room -> resolved.quotaScope(room.evaluation());
            case StarterScreen starter -> resolved.quotaScope(starter.evaluation());
            case EvaluationAnswer ignored -> QuotaScope.EVALUATION;
        };
    }


    private AgentExecution begin(CurrentUser user, Detached origin, Agent agent, ResolvedModelTier resolved, QuotaScope scope) {
        ExecutionRecorder recorder = recorders.getObject();
        // 뜻 판정은 모델을 정하지 못해도 평가가 만든 session 과 평가 몫으로 적는다
        return origin instanceof EvaluationAnswer evaluation
            ? recorder.startDetached(user, agent, resolved.choice(), resolved.tier(), evaluation.session(), ExecutionAdmission.BACKGROUND,
                QuotaScope.EVALUATION)
            : recorder.startDetached(user, agent, resolved.choice(), resolved.tier(), scope);
    }
}

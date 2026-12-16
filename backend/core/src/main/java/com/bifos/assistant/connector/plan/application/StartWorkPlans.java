package com.bifos.assistant.connector.plan.application;

import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.HandoffLoginTurns;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.mcp.plan.application.dto.PlanLoginRequested;
import com.bifos.assistant.orchestration.plan.application.WorkPlanStarts;
import com.bifos.assistant.orchestration.plan.application.dto.LoginStart;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/** 시작 API 와 평가 실행기가 함께 쓰는 계획 카드 서비스다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class StartWorkPlans {

    private final WorkPlanStarts plans;
    private final HandoffLoginTurns loginTurns;
    private final HandoffLoginContinuation continuations;
    private final TurnCancellation turns;
    private final DeployIntake intake;
    private final BackgroundTasks tasks;
    private final ChatService chat;
    private final ConversationEventHub events;
    private final DelegatedTaskCards cards;


    public TaskCardView start(CurrentUser user, Long conversationId, Long workId, Instant plannedAt, Map<String, String> choices) {
        Reservation[] reservation = new Reservation[1];
        LoginStart login = null;
        boolean launched = false;
        try {
            login = plans.request(user, conversationId, workId, plannedAt, choices,
                () -> reservation[0] = reserve(user, conversationId)).orElse(null);
            TaskCardView card = card(user, conversationId, workId)
                .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "일을 찾을 수 없습니다."));
            if (login != null) {
                runLoginCheck(user, conversationId, login, reservation[0]);
                launched = true;
            }
            return card;
        } finally {
            if (!launched && reservation[0] != null) {
                try {
                    if (login != null) {
                        plans.reset(user.id(), login);
                    }
                } finally {
                    release(reservation[0]);
                }
            }
        }
    }


    public Optional<TaskCardView> card(CurrentUser user, Long conversationId, Long workId) {
        return cards.work(user, conversationId, workId);
    }


    private Reservation reserve(CurrentUser user, Long conversationId) {
        Admission admission = intake.admitFollowUp()
            .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_UPDATING, "the service is updating"));
        try {
            return new Reservation(turns.open(user.id(), conversationId), admission);
        } catch (RuntimeException ex) {
            admission.close();
            throw ex;
        }
    }


    private void runLoginCheck(CurrentUser user, Long conversationId, LoginStart start, Reservation reservation) {
        tasks.start("plan-start-" + conversationId, () -> {
            Long[] execution = new Long[1];
            ChatEvent[] completion = new ChatEvent[1];
            try {
                chat.runContinuation(user, conversationId, reservation.handle(), loginInstruction(start), start.originExecutionId(), event -> {
                    if (ChatEvent.STARTED.equals(event.type())) {
                        execution[0] = event.executionId();
                        plans.loginExecution(user.id(), start, execution[0]);
                    }
                    if (event.completesTurn()) {
                        completion[0] = event;
                    } else {
                        events.publish(conversationId, event);
                    }
                });
            } catch (RuntimeException ex) {
                log.warn("계획 시작 turn 에 실패했다 workId={}", start.workId(), ex);
                completion[0] = ChatEvent.error(ErrorCode.INTERNAL_ERROR.name(), "로그인 확인을 시작하지 못했어요.");
            } finally {
                try {
                    loginTurns.finishPlan(user.id(), start, execution[0]);
                    if (completion[0] != null) {
                        events.publish(conversationId, completion[0]);
                    }
                } finally {
                    release(reservation);
                }
            }
        });
    }


    @EventListener
    public void startAutomatically(PlanLoginRequested request) {
        continuations.startPlanWhenIdle(request.user(), request.conversationId(), request.start(), loginInstruction(request.start()));
    }


    private static String loginInstruction(LoginStart start) {
        return "서버가 계획 카드(work_id=" + start.workId() + ")의 로그인 확인을 시작했다. "
            + "사이트가 아직 정해지지 않았으면 사이트를 되묻거나 짐작해 열지 말고 로그인 확인 없이 그 work_id 로 agent_plan_start 를 부른다. "
            + "이때 하위 작업 도중 로그인이 필요해지면 그 작업의 카드에서 받는다. "
            + "사이트가 정해져 있으면 작업 지식에 따라 로그인 상태를 본다. 로그인이 되어 있으면 그 work_id 로 agent_plan_start 를 부른다. "
            + "로그인 화면이면 로그인을 부탁하는 짧은 답으로 마친다. "
            + "사이트가 정해져 있는데 그 화면이 열리지 않거나(접속하지 못한 주소, 오류 화면) 로그인 상태를 확인하지 못하면 agent_plan_start 를 부르지 않고, "
            + "같은 주소를 되풀이해 열지 말고 확인하지 못한 까닭을 그대로 알리는 짧은 답으로 마친다.";
    }


    private void release(Reservation reservation) {
        try {
            turns.close(reservation.handle());
        } finally {
            reservation.admission().close();
        }
    }


    private record Reservation(TurnHandle handle, Admission admission) {
    }
}

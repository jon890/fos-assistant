package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.browser.login.application.LoginWaits;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.connector.workloop.application.dto.LoginExpiryResult;
import com.bifos.assistant.orchestration.application.Subtasks;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 로그인 카드가 만료될 때 그 카드가 멈춘 하위 작업을 함께 끝낸다.
 * 카드 닫기는 호출자가 먼저 조건부로 확정하고, 이 클래스는 그 카드가 만든 현재 하위 작업만 다시 확인해 전이한다.
 */
@Service
@RequiredArgsConstructor
public class WorkLoopExpirations {

    private final SubtaskExecutionRepository executions;
    private final ConnectorHandoffRepository handoffs;
    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks workSubtasks;
    private final SubtaskOfferWaits offers;
    private final LoginWaits loginWaits;


    private List<DelegatedSubtask> waiting(ConnectorAction action) {
        var rows = new ArrayList<>(subtasks.loginFollowers(action.userId(), action.publicId(), action.originExecutionId()));
        Long id = executions.findSubtaskId(action.originExecutionId());
        if (id != null && rows.stream().noneMatch(row -> id.equals(row.id()))) {
            subtasks.findById(id).filter(row -> row.userId().equals(action.userId()))
                .filter(row -> row.status().terminal() || handoffs.inCurrentAttempt(row.id(), action.originExecutionId())).ifPresent(rows::add);
        }
        return rows;
    }


    public LoginExpiryResult classify(ConnectorAction action) {
        var rows = waiting(action);
        if (rows.isEmpty()) {
            return LoginExpiryResult.NO_SUBTASK;
        }
        if (rows.stream().allMatch(row -> row.status().terminal())) {
            return LoginExpiryResult.INVALID_TERMINAL;
        }
        return rows.stream().filter(row -> !row.status().terminal()).allMatch(row -> row.status() == SubtaskStatus.PAUSED)
            ? LoginExpiryResult.EXPIRED : LoginExpiryResult.STALE_ACTIVE;
    }


    /**
     * 카드를 띄운 뒤 그 하위 작업의 다시 찾기를 눌러 새 검색이 대신하는 카드인가. 승인 줄과 결제 묶음의 카드는 아니다. 다른 하위 작업도 이 로그인을 기다리면
     * 아니다. 기다림은 옮겨 온 것이면 하위 작업 줄에, 자기 넘기기로 따라가는 것이면 {@link LoginWaits} 에 있다.
     */
    public boolean retried(ConnectorAction action) {
        Long id = executions.findSubtaskId(action.originExecutionId());
        return id != null && action.status() == null && action.paymentRootId() == null && !loginWaits.leads(action.publicId())
            && offers.retriedSince(id, action.handoff().at())
            && subtasks.loginFollowers(action.userId(), action.publicId(), action.originExecutionId()).stream().allMatch(row -> id.equals(row.id()));
    }


    @Transactional
    public LoginExpiryResult expire(ConnectorAction action, Instant now) {
        for (var row : waiting(action)) {
            if (!row.status().terminal() && !workSubtasks.expireLoginWaitLocked(action.userId(), row.id(), row.currentExecutionId(), row.updatedAt(), now)) {
                return LoginExpiryResult.STALE_ACTIVE;
            }
        }
        return LoginExpiryResult.EXPIRED;
    }
}

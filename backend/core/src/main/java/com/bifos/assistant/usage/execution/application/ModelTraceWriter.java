package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.ModelTraceFacts;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 받은 모델 왕복과 턴 종료 표식을 그 실행의 사건 줄로 한 번씩 남긴다(docs/features/admin/response-time-trends/design.md 「PR2에서 모델 왕복을 보낸다」).
 *
 * <p>실행 줄을 잠그고 같은 실행, session, 턴, 요청의 줄이 있는지 본 뒤 저장한다. 같은 기록이 늦게 다시 오거나 순서가 바뀌어 와도 처음 받은
 * 값만 남는다. 묶음 집계도 같은 실행 줄 잠금으로 받기와 순서를 맞춘다. 실행이 끝난 뒤에 온 기록이면 같은 트랜잭션에서 금액을 다시 정산한다.
 *
 * <p>실시간 사건은 스트림이 메모리에서 양수 번호를 매기므로, 실행 중에 도착한 이 줄이 그 번호를 먼저 쓰면 다음 사건 저장이
 * {@code uk_execution_event_seq} 에 걸린다. 그래서 0 아래로 하나씩 내려가는 음수 번호를 쓴다.
 *
 * <p>같은 까닭으로 실행 중에 적는 로그인 유지 줄({@code LOGIN_KEPT})도 여기서 같은 음수 번호로 적는다(docs/features/browser/login-keep/design.md
 * 「켠 사실의 기록」). 그 포트를 {@code browser} 가 갖고 실행 기록은 위 패키지인 {@code usage} 가 가지므로 이 클래스가 구현한다.
 */
@Service
@RequiredArgsConstructor
public class ModelTraceWriter implements LoginKeepRecords {

    /** {@link ExecutionEvent#loginKept} 가 쓰는 {@code detail} 모양이다. */
    private static final Pattern KEPT_DETAIL = Pattern.compile("\\{\"site\":\"([a-z0-9.-]+)\"}");

    private final AgentExecutionRepository executions;
    private final ExecutionEventRepository events;
    private final ExecutionCostSettlement settlement;
    private final Clock clock;


    /**
     * @param executionId 서버가 정한 실행
     * @param childSession 등록된 Hermes 하위 에이전트 session 의 기록인가
     * @return 새로 저장했으면 참. 실행이 없거나 이미 같은 줄이 있으면 거짓
     */
    @Transactional
    public boolean receive(Long executionId, ModelTraceFacts trace, boolean childSession) {
        Optional<AgentExecution> locked = executions.lockById(executionId);
        if (locked.isEmpty()) {
            return false;
        }
        if (events.existsByExecutionIdAndHermesSessionIdAndModelTurnKeyAndModelRequestKey(
            executionId, trace.sessionId(), trace.turnKey(), trace.dedupeKey())) {
            return false;
        }
        int sequence = events.firstNegativeSequence(executionId) - 1;
        events.save(ExecutionEvent.modelTrace(executionId, sequence, trace, childSession, clock.instant()));
        if (!childSession) {
            settlement.resettle(locked.get());
        }
        return true;
    }


    /** 서버가 로그인 상태 유지를 켠 사이트를 그 실행에 사이트마다 한 줄 적는다. 실행 줄이 없거나 다른 사용자의 실행이면 적지 않는다. */
    @Override
    @Transactional
    public void kept(Long userId, Long originExecutionId, List<String> sites) {
        if (executions.lockById(originExecutionId).filter(execution -> userId.equals(execution.userId())).isEmpty()) {
            return;
        }
        int sequence = events.firstNegativeSequence(originExecutionId);
        for (String site : sites) {
            events.save(ExecutionEvent.loginKept(originExecutionId, --sequence, site, clock.instant()));
        }
    }


    /** 그 실행들에서 서버가 로그인 상태 유지를 켠 사이트다. 겹치지 않게 적은 순서대로 돌려준다. 답 끝 안내가 읽는다. */
    @Transactional(readOnly = true)
    public List<String> keptSites(Collection<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> sites = new LinkedHashSet<>();
        for (String detail : events.findLoginKeptDetails(executionIds)) {
            Matcher matcher = KEPT_DETAIL.matcher(detail == null ? "" : detail);
            if (matcher.matches()) {
                sites.add(matcher.group(1));
            }
        }
        return List.copyOf(sites);
    }
}

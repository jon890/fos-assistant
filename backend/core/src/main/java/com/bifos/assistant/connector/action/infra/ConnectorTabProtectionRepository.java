package com.bifos.assistant.connector.action.infra;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 승인 줄이 지키는 브라우저 탭을 읽는다. 중계의 탭 닫기와 비서의 화면 읽기가 건드리지 않을 탭을 여기서 얻는다. */
public interface ConnectorTabProtectionRepository extends Repository<ConnectorAction, Long> {

    /** 탭 보호. 0 은 없음, 1 은 호출 범위의 구매 넘김만, 2 는 그 밖. 닫기는 범위를 비운다. {@code yielded} 는 새 카드에 자리를 내줘 탭을 지키지 않는 카드다. */
    @Query("""
            select coalesce(max(case
                when a.risk = PURCHASE and a.status = :waiting and a.waiting.step = :agent
                    and a.expiresAt > :now and a.waiting.since >= :since and a.conversationId = :conversationId
                    and (a.handoff.need is null or (a.handoff.need = UNEXPECTED_PAGE and a.handoff.closedAt is not null))
                    and ((:subtaskId is null and not exists (
                            select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId is not null))
                        or exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId = :subtaskId))
                then 1 else 2 end), 0)
            from ConnectorAction a
            where a.userId = :userId and a.handoff.tab = :tab
                and ((a.conversationId is not null and a.handoff.need is not null and a.handoff.closedAt is null
                        and a.handoff.at >= :since and a.id not in :yielded)
                    or (a.status = :waiting and a.expiresAt > :now and a.waiting.since >= :since))
            """)
    int tabProtection(@Param("userId") Long userId, @Param("tab") String tab, @Param("since") Instant since,
        @Param("now") Instant now, @Param("waiting") ActionStatus waiting, @Param("agent") String agent,
        @Param("conversationId") Long conversationId, @Param("subtaskId") Long subtaskId, @Param("yielded") Collection<Long> yielded);


    /**
     * 그 사용자의 보호받는 탭과 보호 값이다. 값의 뜻과 조건은 {@link #tabProtection} 과 같고, 탭마다 한 줄 {@code [탭 번호, 값]} 이다. 브라우저 서비스에 읽지 않을
     * 창을 한 번에 보내려고 둔다.
     */
    @Query("""
            select a.handoff.tab, max(case
                when a.risk = PURCHASE and a.status = :waiting and a.waiting.step = :agent
                    and a.expiresAt > :now and a.waiting.since >= :since and a.conversationId = :conversationId
                    and (a.handoff.need is null or (a.handoff.need = UNEXPECTED_PAGE and a.handoff.closedAt is not null))
                    and ((:subtaskId is null and not exists (
                            select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId is not null))
                        or exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId = :subtaskId))
                then 1 else 2 end)
            from ConnectorAction a
            where a.userId = :userId and a.handoff.tab is not null
                and ((a.conversationId is not null and a.handoff.need is not null and a.handoff.closedAt is null
                        and a.handoff.at >= :since and a.id not in :yielded)
                    or (a.status = :waiting and a.expiresAt > :now and a.waiting.since >= :since))
            group by a.handoff.tab
            """)
    List<Object[]> tabProtections(@Param("userId") Long userId, @Param("since") Instant since, @Param("now") Instant now,
        @Param("waiting") ActionStatus waiting, @Param("agent") String agent, @Param("conversationId") Long conversationId,
        @Param("subtaskId") Long subtaskId, @Param("yielded") Collection<Long> yielded);
}

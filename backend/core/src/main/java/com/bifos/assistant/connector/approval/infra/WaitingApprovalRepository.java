package com.bifos.assistant.connector.approval.infra;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 작업 보드가 읽는 판정 줄의 질의다(docs/features/agent/work-tree/design.md 의 「작업이 되는 것과 열」). 읽기만 한다. */
public interface WaitingApprovalRepository extends Repository<ConnectorAction, Long> {

    /**
     * 사람이 해야 하거나 실행 중인 그 사용자의 판정 줄이다. 대화가 있는 줄만 읽는다. 열린 상태(답을 기다림, 실행 중, 사람 기다림), 주인이 확인하지 않은 결과 모름과
     * 실행하지 못한 줄, 상태와 관계없이 넘기기가 닫히지 않은 줄이다. 사용자 색인({@code idx_connector_action_user_created} 의 앞쪽)으로 그 사용자의 판정 줄을
     * 읽는다. 줄 번호 순이다.
     */
    @Query("""
        select a from ConnectorAction a
        where a.userId = :userId and a.conversationId is not null
          and (a.status in :open
            or (a.status = :unknown and a.acknowledgedAt is null)
            or (a.status = :rejected and a.errorCode in :unexecuted and a.acknowledgedAt is null)
            or (a.handoff.need is not null and a.handoff.closedAt is null))
        order by a.id
        """)
    List<ConnectorAction> findWaitingOf(@Param("userId") Long userId, @Param("open") Collection<ActionStatus> open,
        @Param("unknown") ActionStatus unknown, @Param("rejected") ActionStatus rejected,
        @Param("unexecuted") Collection<String> unexecuted);


    /** 그 사용자의 공개 번호 줄이다. 남의 줄은 없다. */
    List<ConnectorAction> findByUserIdAndPublicIdIn(Long userId, Collection<UUID> publicIds);
}

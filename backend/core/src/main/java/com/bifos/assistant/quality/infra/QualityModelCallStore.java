package com.bifos.assistant.quality.infra;

import com.bifos.assistant.quality.application.dto.ModelCallNotice;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage.ExpectedTurn;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage.TurnCounts;
import com.bifos.assistant.quality.domain.QualityModelCall;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 호출 순번과 턴 종료를 저장하고 기존 실행 줄로 집계 대상을 확인한다. */
@Repository
@RequiredArgsConstructor
public class QualityModelCallStore {

    private final JdbcClient jdbc;
    private final EntityManager entities;


    public Optional<Long> executionId(Long groupId, String profile, ModelCallNotice notice) {
        if (notice.rootSessionId().equals(notice.sessionId())) {
            return rootExecution(groupId, profile, notice);
        }
        return jdbc.sql("""
                select e.id from hermes_session_binding b
                join agent_execution e on e.id = b.origin_execution_id
                join app_user u on u.id = e.user_id
                where b.profile_name = :profile and e.profile_name = :profile
                  and b.session_id = :session and b.root_session_id = :root and e.hermes_session_id = :root
                  and u.evaluation = true and u.group_id = :group
                """)
            .param("profile", profile).param("session", notice.sessionId()).param("root", notice.rootSessionId()).param("group", groupId)
            .query(Long.class).optional();
    }


    private Optional<Long> rootExecution(Long groupId, String profile, ModelCallNotice notice) {
        // JPA 는 시각을 UTC 로 저장한다. Timestamp 를 넘기면 드라이버가 JVM 기본 시간대의 벽시계로 바꿔 비교가 어긋나므로 UTC 벽시계를 넘긴다.
        LocalDateTime observed = LocalDateTime.ofInstant(Instant.ofEpochMilli(notice.observedAt()), ZoneOffset.UTC);
        List<Long> candidates = jdbc.sql("""
                select e.id from agent_execution e
                join app_user u on u.id = e.user_id
                where e.profile_name = :profile and e.hermes_session_id = :root
                  and e.started_at <= :observed and (e.finished_at is null or e.finished_at >= :observed)
                  and u.evaluation = true and u.group_id = :group
                limit 2
                """)
            .param("profile", profile).param("root", notice.rootSessionId()).param("group", groupId)
            .param("observed", observed)
            .query(Long.class).list();
        return candidates.size() == 1 ? Optional.of(candidates.getFirst()) : Optional.empty();
    }


    /** 같은 순번이 재전송되면 최초로 받은 값을 보존한다. 호출자는 실행 슬롯 잠금 안에서 부른다. */
    public void record(Long runId, long executionId, ModelCallNotice notice) {
        QualityModelCall.Key key = new QualityModelCall.Key(runId, notice.sessionId(), notice.turnId(), notice.sequence());
        if (entities.find(QualityModelCall.class, key) == null) {
            entities.persist(new QualityModelCall(key, executionId, notice.expected()));
        }
    }


    public ModelCallCoverage coverage(Long runId, String sessionPrefix) {
        return new ModelCallCoverage(expected(sessionPrefix), turns(runId));
    }


    private List<ExpectedTurn> expected(String sessionPrefix) {
        return jdbc.sql("""
                select e.id, e.hermes_session_id as session_id, (e.finished_at is not null) as ended
                from agent_execution e where e.hermes_session_id like :prefix
                  and (e.submitted_at is not null or e.hermes_run_id is not null)
                union all
                select e.id, b.session_id, (b.stopped_at is not null) as ended
                from agent_execution e join hermes_session_binding b on b.origin_execution_id = e.id
                where e.hermes_session_id like :prefix
                """)
            .param("prefix", sessionPrefix + "%")
            .query((row, index) -> new ExpectedTurn(row.getLong(1), row.getString(2), row.getBoolean(3))).list();
    }


    private List<TurnCounts> turns(Long runId) {
        return jdbc.sql("""
                select execution_id, session_id, sum(case when sequence_no > 0 then 1 else 0 end),
                    max(sequence_no), max(expected_count)
                from quality_model_call where quality_run_id = :run
                group by execution_id, session_id, turn_key
                """)
            .param("run", runId)
            .query((row, index) -> new TurnCounts(row.getLong(1), row.getString(2), row.getInt(3), row.getInt(4),
                row.getObject(5, Integer.class)))
            .list();
    }


    public void clear(Long runId) {
        jdbc.sql("delete from quality_model_call where quality_run_id = :run").param("run", runId).update();
    }
}

package com.bifos.assistant.usage.execution.infra;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 실행 줄의 {@code token_source} 만 다루는 저장소다(docs/features/runtime-abstraction/design.md 의 「토큰 기록」).
 *
 * <p>{@code AgentExecution} 과 그 저장소가 파일 길이 상한에 닿아 엔티티에 매핑하지 않고 이 저장소의 네이티브 SQL 로만 쓰고 읽는다.
 * 엔티티 저장은 이 칸을 모르므로 덮지 않는다.
 */
public interface ExecutionTokenSourceRepository extends Repository<AgentExecution, Long> {

    /** 끝난 실행의 토큰 출처를 적는다. 값은 {@code TokenSource} 의 이름이다. 트랜잭션은 {@code ExecutionTokenSources} 가 연다. */
    @Modifying
    @Query(value = "update agent_execution set token_source = :source where id = :id", nativeQuery = true)
    int record(@Param("id") Long id, @Param("source") String source);


    /** 그 실행의 토큰 출처다. 적지 않은 실행은 비어 있다. */
    @Query(value = "select token_source from agent_execution where id = :id", nativeQuery = true)
    Optional<String> find(@Param("id") Long id);
}

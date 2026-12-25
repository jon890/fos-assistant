package com.bifos.assistant.orchestration.subtask.infra;

import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 일마다 적는 자동 로그인 진행 칸만 읽고 쓴다. 적은 적이 없으면 빈 글로 읽는다. */
public interface WorkLoginRepository extends Repository<DelegatedSubtask, Long> {

    @Query(value = "select coalesce(browser_logins, '') from agent_execution where id = :id and user_id = :userId for update", nativeQuery = true)
    List<String> lockExecution(@Param("id") Long id, @Param("userId") Long userId);


    @Query(value = "select coalesce(browser_logins, '') from delegated_subtask where id = :id and user_id = :userId for update", nativeQuery = true)
    List<String> lockSubtask(@Param("id") Long id, @Param("userId") Long userId);


    @Modifying
    @Query(value = "update agent_execution set browser_logins = :json where id = :id", nativeQuery = true)
    int writeExecution(@Param("id") Long id, @Param("json") String json);


    @Modifying
    @Query(value = "update delegated_subtask set browser_logins = :json where id = :id", nativeQuery = true)
    int writeSubtask(@Param("id") Long id, @Param("json") String json);
}

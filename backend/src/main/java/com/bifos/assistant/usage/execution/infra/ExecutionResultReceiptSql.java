package com.bifos.assistant.usage.execution.infra;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 위임 결과의 수신자를 경쟁 요청에서도 한 줄에 기록하는 SQL 이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ExecutionResultReceiptSql {

    // DISTINCT 로 조회를 구체화해 MySQL 이 UPDATE 대상 표를 직접 읽지 않게 한다.
    static final String RECORD_RECEIVER = """
            update agent_execution
            set result_received_by_execution_id = :receiverId
            where id = :id and id <> :receiverId and (
                result_received_by_execution_id is null or (
                    exists (
                        select 1 from (
                            select distinct id from agent_execution
                            where id = :receiverId and parent_execution_id is null and delegation_key is null
                        ) root_receiver
                    )
                    and exists (
                        select 1 from (
                            select distinct r.id, r.conversation_id, r.parent_execution_id, r.delegation_key, r.status
                            from agent_execution target
                            join agent_execution r on r.id = target.result_received_by_execution_id
                            where target.id = :id
                        ) previous_receiver
                        where previous_receiver.id = agent_execution.result_received_by_execution_id
                            and (
                                previous_receiver.parent_execution_id is not null
                                or previous_receiver.delegation_key is not null
                                or (previous_receiver.status <> 'RUNNING' and not exists (
                                    select 1 from chat_message m
                                    where m.execution_id = previous_receiver.id
                                      and m.conversation_id = previous_receiver.conversation_id
                                      and m.role = 'ASSISTANT'
                                ))
                            )
                    )
                )
            )
            """;
}

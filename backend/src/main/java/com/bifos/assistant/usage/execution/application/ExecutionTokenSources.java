package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.runtime.domain.type.TokenSource;
import com.bifos.assistant.usage.execution.infra.ExecutionTokenSourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 끝난 실행의 토큰 출처를 실행 줄에 적는다. 비교 표가 빈 토큰 칸이 「런타임이 주지 않았다」 인지 「읽지 못했다」 인지 이 값으로 나눈다.
 *
 * <p>엔티티가 이 칸을 매핑하지 않아 전용 UPDATE 로 적는다({@link ExecutionTokenSourceRepository}).
 */
@Service
@RequiredArgsConstructor
public class ExecutionTokenSources {
    private final ExecutionTokenSourceRepository repository;


    @Transactional
    public void record(Long executionId, TokenSource source) {
        repository.record(executionId, source.name());
    }
}

package com.bifos.assistant.usage.execution.infra.projection;

import com.bifos.assistant.usage.execution.infra.repository.ExecutionStepRepository;
/**
 * {@link ExecutionStepRepository} 가 읽는 하위 작업의 도구 완료 줄 하나다. {@code purposeKeyId} 가 있으면 {@code purpose} 는 암호문이다.
 */
public interface SubtaskStepRow {

    Long getEventId();


    Long getExecutionId();


    /** 사건 줄을 남긴 실행의 주인이다. 목적의 AAD 에 쓴다. */
    Long getUserId();


    /** 다리 도구 줄은 plugin 기록이 본 실제 이름이다. */
    String getToolName();


    /** Hermes 가 적은 도구 이름이다. 중계 도구 줄은 중계 도구의 이름이다. 실행 기록 화면처럼 덧붙임 공개 판단에 쓴다. */
    String getRecordedToolName();


    String getDetail();


    /** 같은 호출의 시작 줄에 저장된 덧붙임이다. 검색어나 읽은 주소가 시작 줄에만 있는 도구일 때만 읽는다. */
    String getStartedDetail();


    Long getDurationMs();


    Boolean getFailed();


    String getErrorType();


    String getPurpose();


    Long getPurposeKeyId();
}

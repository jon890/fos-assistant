package com.bifos.assistant.usage.execution.application.dto;

import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import java.util.List;

/**
 * 실행을 시작할 때 함께 적는 실행 당시의 상태. 모르는 값은 null 이다.
 *
 * <p>{@code instructionsHash} 는 그 실행에 넣은 {@code instructions} 의 SHA-256 앞 16바이트다.
 * 본문은 개인 Memory 를 담고 있어 어느 칸에도 저장하지 않는다.
 *
 * <p>{@code runtimeFingerprint} 는 아직 값을 얻는 경로가 없어 항상 null 로 들어온다.
 *
 * <p>{@code contextOmittedItems} 는 자리가 없어 그 실행의 문맥에서 빠진 Memory 항목 수다.
 *
 * <p>{@code sources} 는 그 실행의 문맥에 실은 항목의 참조를 실은 순서대로 담는다. null 이면 빈 목록이다(ADR-071).
 *
 * <p>{@code fromUnattendedWork} 는 사람이 시작하지 않은 일에서 나온 실행인지다. 문맥을 이 값으로 조립했으므로 같은 값을 실행 줄에 적는다.
 *
 * <p>{@code viewOnly} 는 바깥 서비스를 보기만 하는 실행인지다. 뒤따르는 실행이 이 값을 물려받는다.
 *
 * <p>{@code scheduledRunId} 는 이 실행이 속한 예약 작업 발화의 번호다. 예약 작업의 기본 비서 실행과 그 일을 이어 가는 답만 {@link #withScheduledRun} 으로 적는다.
 *
 * <p>{@code quotaScope} 는 하루 한도의 어느 쪽에 드는 실행인지다. 모델을 정한 뒤에야 알 수 있어 {@link #withQuotaScope} 로 적는다.
 */
public record ExecutionContextSnapshot(
    Long contextChars,
    String runtimeFingerprint,
    String instructionsHash,
    Integer contextOmittedItems,
    List<ContextSourceRef> sources,
    Boolean fromUnattendedWork,
    Boolean viewOnly,
    Long scheduledRunId,
    QuotaScope quotaScope) {

    public ExecutionContextSnapshot {
        sources = sources == null ? List.of() : List.copyOf(sources);
    }


    /** 모델을 정하기 전의 상태다. */
    public ExecutionContextSnapshot(
        Long contextChars, String runtimeFingerprint, String instructionsHash, Integer contextOmittedItems, List<ContextSourceRef> sources,
        Boolean fromUnattendedWork, Boolean viewOnly) {
        this(contextChars, runtimeFingerprint, instructionsHash, contextOmittedItems, sources, fromUnattendedWork, viewOnly, null, null);
    }


    /** 하루 한도의 어느 쪽에 드는지를 적은 새 값을 낸다. */
    public ExecutionContextSnapshot withQuotaScope(QuotaScope scope) {
        return new ExecutionContextSnapshot(
            contextChars, runtimeFingerprint, instructionsHash, contextOmittedItems, sources, fromUnattendedWork, viewOnly, scheduledRunId, scope);
    }


    /** 이 실행이 속한 예약 작업 발화를 적은 새 값을 낸다. 속한 발화가 없으면 null 을 준다. */
    public ExecutionContextSnapshot withScheduledRun(Long runId) {
        return new ExecutionContextSnapshot(
            contextChars, runtimeFingerprint, instructionsHash, contextOmittedItems, sources, fromUnattendedWork, viewOnly, runId, quotaScope);
    }


    /** 어떤 일에서 나온 실행인지 모르는 경로가 쓴다. */
    public ExecutionContextSnapshot(
        Long contextChars, String runtimeFingerprint, String instructionsHash, Integer contextOmittedItems, List<ContextSourceRef> sources) {
        this(contextChars, runtimeFingerprint, instructionsHash, contextOmittedItems, sources, null, null);
    }


    /** 사람이 시작하지 않은 일에서 나왔는지를 적은 새 값을 낸다. */
    public ExecutionContextSnapshot withOrigin(boolean fromUnattended) {
        return new ExecutionContextSnapshot(contextChars, runtimeFingerprint, instructionsHash, contextOmittedItems, sources, fromUnattended, viewOnly,
            scheduledRunId, quotaScope);
    }


    /** 실은 항목의 참조를 남기지 않는 경로가 쓴다. */
    public ExecutionContextSnapshot(
        Long contextChars, String runtimeFingerprint, String instructionsHash, Integer contextOmittedItems) {
        this(contextChars, runtimeFingerprint, instructionsHash, contextOmittedItems, List.of());
    }


    /** 빠진 항목 수를 모르는 경로가 쓴다. */
    public ExecutionContextSnapshot(Long contextChars, String runtimeFingerprint, String instructionsHash) {
        this(contextChars, runtimeFingerprint, instructionsHash, null, List.of());
    }


    /** 남길 상태가 글자 수뿐일 때 쓴다. */
    public static ExecutionContextSnapshot ofChars(Long contextChars) {
        return new ExecutionContextSnapshot(contextChars, null, null, null, List.of());
    }
}

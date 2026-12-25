package com.bifos.assistant.proactive.organize.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 하루 정리 실행기의 설정이다(ADR-20261204 / memory-job-runs).
 *
 * @param enabled 실행기를 돌릴지다. 기본값은 {@code application.yml} 이 끈다. fos-ctx 가 바깥에 닿는 안전 목록 도구를 묻는 버전으로 배포되기 전에는 그
 * 도구를 막을 수 없어 열지 않는다. 배포 순서는 {@code docs/features/memory/memory-capture-rules/design.md} 의 「실패와 일관성」 이 갖는다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.memory-organize")
public record MemoryOrganizeProperties(Boolean enabled) {

    /** 환경 변수를 빈 값으로 넘기면 null 로 묶인다. 기동을 멈추지 않고 끈 것으로 읽는다. */
    public MemoryOrganizeProperties {
        enabled = enabled != null && enabled;
    }
}

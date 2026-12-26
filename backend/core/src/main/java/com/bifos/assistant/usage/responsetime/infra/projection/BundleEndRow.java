package com.bifos.assistant.usage.responsetime.infra.projection;

/** 왕복 집계를 적을 묶음의 20번째 실행이다. 단계 범위면 {@code tier} 가 차 있다. */
public interface BundleEndRow {

    Long getId();


    Long getUserId();


    String getKind();


    String getTier();


    Integer getSeq();
}

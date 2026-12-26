package com.bifos.assistant.usage.responsetime.infra.projection;

/** 종류마다 센 값 하나다. 마지막 순번이나 결과 대기 수다. */
public interface KindCountRow {

    String getKind();


    Long getTotal();
}

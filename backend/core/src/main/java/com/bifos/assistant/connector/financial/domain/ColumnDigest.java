package com.bifos.assistant.connector.financial.domain;

/** 금융 줄의 DB 해시 칸을 계산한다. key 를 읽는 일은 구현이 맡아, 스냅숏은 key 의 위치를 모른다. */
@FunctionalInterface
public interface ColumnDigest {

    /**
     * 칸에 저장할 해시다.
     *
     * @param purpose 칸 이름. 같은 원문도 칸마다 다른 값이 된다
     */
    String of(String purpose, String value);
}

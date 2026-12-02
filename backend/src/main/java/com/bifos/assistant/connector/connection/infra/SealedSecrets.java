package com.bifos.assistant.connector.connection.infra;

/** 연결 줄 암호문 칸 둘의 읽기 모양이다. 값이 없으면 두 칸이 null 이다. {@link ConnectorConnectionRepository#readSecrets} 가 낸다. */
public interface SealedSecrets {
    String getSealed();


    Long getKeyId();
}

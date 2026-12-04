package com.bifos.assistant.deploy.domain.type;

/** 받지 않기를 닫은 까닭이다. DB 에 이름 그대로 저장된다. */
public enum PauseCloseReason {
    /** 배포가 재시작을 마치고 풀었다. */
    RELEASED,
    /** 켠 뒤 정한 시간 안에 끊길 일이 없어지지 않아 이번 배포를 접었다. */
    ABORTED,
    /** 끊길 일이 없다고 답한 뒤 정한 시간이 지나도 배포가 풀지 않아 서버가 풀었다. */
    AUTO_RELEASED
}

package com.bifos.assistant.acp.infra;

/**
 * 런타임이 ACP 응답 밖에 남기는 사용량 기록이다. prompt 의 답에 사용량을 넣지 않고 자기 파일에만 남기는 런타임의 구현이 준다.
 *
 * <p>부르는 쪽은 이 기록을 모른다. ACP 구현이 실행 결과의 토큰과 모델 칸으로 옮긴다(docs/features/runtime-abstraction/design.md
 * 의 「토큰 기록」).
 */
interface AcpUsageLedger {

    /** prompt 를 보내기 직전의 기록 끝 자리다. 그 뒤에 쌓인 기록만 이 실행의 것으로 본다. 기록이 아직 없으면 0 이다. */
    long mark(String unit);


    /**
     * {@code mark} 뒤에 그 세션이 쌓은 사용량을 더한다.
     *
     * @return 기록을 찾지 못했거나 모양이 달라 읽지 못했으면 null. 까닭은 구현이 경고 로그로 남긴다
     */
    AcpUsageReading read(String unit, long mark, String sessionId);
}

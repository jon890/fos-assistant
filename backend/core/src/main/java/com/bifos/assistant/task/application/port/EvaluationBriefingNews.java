package com.bifos.assistant.task.application.port;

import java.util.List;

/**
 * 평가 실행이 평가 전용 사용자의 아침 브리핑에 넣을 가상 소식이다(docs/features/admin/scenario-checks/design.md 의 「외부 서비스와 브리핑」).
 *
 * <p>품질 모듈이 구현한다. 브리핑 발화는 이 줄을 기본 비서에 붙은 브리핑 연결의 줄 도구 결과처럼 읽는다. 평가 실행이 준비한 사용자가 아니면 늘 빈 목록이라
 * 일반 사용자의 브리핑 입력은 바뀌지 않는다.
 */
public interface EvaluationBriefingNews {

    /** 그 사용자에게 준비한 가상 소식 줄이다. 없으면 빈 목록이다. */
    List<String> lines(Long userId);
}

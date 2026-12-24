package com.bifos.assistant.proactive.check.domain;

/**
 * 보고가 「새로 알릴 것」 으로 알린 발견 하나다. 주제 키가 있는 발견만 남긴다. 다음 살펴보기 입력의 「최근 보고에서 알린 것」 에 실어, 이미 알렸는지를
 * 모델이 보고 정하게 한다.
 *
 * @param title 모델이 쓴 제목이다. 입력에 실을 때 {@code <external-data>} 로 감싼다
 * @param fact 모델이 적은 첫 사실이다. 마감일처럼 다음에 달라졌는지 견줄 값이라 함께 싣는다. 적지 않았거나 이 칸이 없던 옛 보고면 null 이다
 */
public record ReportedFinding(String topicKey, String sourceUrl, String title, String fact) {
}

package com.bifos.assistant.proactive.check.domain;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.util.List;

/**
 * 보고가 「새로 알릴 것」 으로 알린 발견 하나다. 주제 키가 있는 발견만 남긴다. 다음 살펴보기 입력의 「최근 보고에서 알린 것」 에 실어, 이미 알렸는지를
 * 모델이 보고 정하게 한다.
 *
 * @param title 모델이 쓴 제목이다. 입력에 실을 때 {@code <external-data>} 로 감싼다
 * @param facts 모델이 적은 사실 모두다. 다음에 달라졌는지 견줄 값이라 함께 싣는다. 칸 수와 글자 수는 결과 블록의 상한을 따른다. 사실 하나만
 * {@code fact} 에 적은 옛 보고는 한 칸으로, 사실이 없는 옛 보고는 빈 목록으로 읽는다
 * @param factsCut 결과 블록의 상한을 넘어 {@code facts} 가 모델이 적은 것과 다르면 참이다
 */
public record ReportedFinding(
    String topicKey,
    String sourceUrl,
    String title,
    @JsonAlias("fact") @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY) List<String> facts,
    boolean factsCut) {

    public ReportedFinding {
        facts = facts == null ? List.of() : List.copyOf(facts);
    }
}

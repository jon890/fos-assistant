package com.bifos.assistant.hermes.application.dto;

import java.util.List;

/**
 * 한 버전의 바뀐 점이다. 글자는 서식을 풀지 않고 그대로 담는다.
 *
 * @param version {@code 0.2.0} 같은 숫자 세 자리
 * @param date 그 항목을 적은 날짜. {@code YYYY-MM-DD}
 * @param items 사용자가 읽는 바뀐 점 줄. 1~10개
 */
public record ConnectorChange(String version, String date, List<String> items) {

    public ConnectorChange {
        items = List.copyOf(items);
    }
}

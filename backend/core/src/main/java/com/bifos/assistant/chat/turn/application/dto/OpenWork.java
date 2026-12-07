package com.bifos.assistant.chat.turn.application.dto;

import java.util.List;

/**
 * 이 대화에서 맡긴 일 가운데 끝나지 않은 일 하나다(docs/features/chat/mid-turn-message/design.md 의 「맡긴 일 구역」). 판단 입력과 맡긴 일 구역이 함께 쓴다.
 *
 * @param key 카드 열쇠. {@code task:<taskId>} 나 {@code work:<workId>} 다. 판단 결과가 이 값으로 그만둘 일을 가리킨다
 * @param title 일의 제목. 모델이 쓴 글이라 입력에 넣을 때 감싼다
 * @param state 카드 상태({@code RUNNING}, {@code NEEDS_ACTION})
 * @param lines 하위 작업마다 이름과 상태
 */
public record OpenWork(String key, String title, String state, List<Line> lines) {

    public OpenWork {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }


    /** 하위 작업 한 줄이다. */
    public record Line(String name, String state) {
    }
}

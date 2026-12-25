package com.bifos.assistant.usage.tree.application.dto;

/**
 * 새 하위 실행에 부르는 쪽이 알려 주는 출처다. 부모가 있으면 부모의 값과 함께 보고 하나라도 참이면 참이다.
 *
 * @param fromUnattendedWork 사람이 시작하지 않은 일에서 나왔는가. 습관 문서를 받는지와, 예약 제안이 부탁으로 세는지에 쓴다
 * @param viewOnly 사용자가 없을 때 돌아 바깥 서비스를 보기만 하는가. 사용자가 단추로 연 살펴보기에서 나온 일은 앞의 값이 참이어도 거짓이다
 * @param evaluation 품질 평가가 연 일인가. 하루 한도에서 뺀다
 */
public record RunOrigin(boolean fromUnattendedWork, boolean viewOnly, boolean evaluation) {

    /** 부모의 값만 물려받는다. */
    public static final RunOrigin INHERITED = new RunOrigin(false, false, false);
}

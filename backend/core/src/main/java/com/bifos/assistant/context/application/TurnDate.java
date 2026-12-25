package com.bifos.assistant.context.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 모든 실행의 turn 전용 지시 끝에 붙이는 오늘 날짜 한 줄이다. 대화, 예약 작업, 먼저 살펴보기와 그 실행이 맡긴 자식이 모두 받는다.
 *
 * <p>Hermes 가 시스템 지시문에 넣는 날짜는 UTC 라 한국 시간 0시부터 9시까지 전날이다. 이 줄이 없으면 아침에 도는 실행이 하루 전으로 안다.
 *
 * <p>공통 답변 지침에 넣지 않는다. 넣으면 {@code instructions_hash} 가 날마다 바뀌어 지문으로 지침 변경을 찾지 못한다. Hermes 가 넣는 날짜는
 * 문맥을 마지막으로 다시 만든 때의 것이라 turn 마다 갱신되지 않는다({@code hermes/docs/contract/settings-api.md} 의 「웹 검색 서비스」).
 */
@Component
@RequiredArgsConstructor
public class TurnDate {
    /** 날짜 줄 끝에 붙는, 날짜를 검색하지 말라는 문장이다. */
    public static final String NO_SEARCH = "오늘 날짜와 요일을 묻거나 날짜를 셀 때는 이 줄을 그대로 쓰고, 날짜를 확인하려고 검색하지 않는다.";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy년 M월 d일 EEEE", Locale.KOREAN);

    private final Clock clock;
    private final ServiceTimeProperties serviceTime;


    /**
     * 지금의 한국 날짜와 요일을 적은 한 줄이다.
     *
     * <p>날짜만 적으면 모델이 공통 검색 지침의 「오늘·이번 주 질문은 날짜 범위를 넣어 검색」 을 날짜 질문에도 적용해 매번 날짜를 검색했다(2026-12-16
     * 로컬 실측 33번 모두). 검색 결과의 날짜가 이 줄과 다르면 답이 흔들리므로, 날짜와 요일은 이 줄로 답하고 검색하지 않는다고 함께 적는다.
     */
    public String line() {
        ZonedDateTime now = clock.instant().atZone(serviceTime.zone());
        return "오늘은 " + DATE.format(now) + "이다(한국 시간). " + NO_SEARCH;
    }


    /** 지시 끝에 날짜 줄을 붙인다. 지시가 비어 있으면 날짜 줄만 돌려준다. */
    public String appendTo(String instructions) {
        String line = line();
        return instructions == null || instructions.isBlank() ? line : instructions + "\n\n" + line;
    }
}

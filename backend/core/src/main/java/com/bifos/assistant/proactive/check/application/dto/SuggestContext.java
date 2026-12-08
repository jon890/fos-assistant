package com.bifos.assistant.proactive.check.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 비서 제안 실행 한 번의 입력 재료다(docs/features/agent/task-catalog/design.md 의 「제안 실행(PR3)」 의 「입력」). {@code taskcatalog} 가 모아 넘긴다.
 * {@code proactive} 는 {@code task}, {@code finishedwork}, {@code usecase} 보다 아래층이라 직접 읽지 않는다.
 *
 * @param dayStart 그날 제안 하루가 시작한 때(서비스 시간대 04:00). 여는 자리의 잠금 안에서 그날 줄이 있는지 이 시각부터 본다
 * @param openWorks 이어서 하기에 있는 일의 이름 후보. 같은 일을 새 제안으로 내지 않게 한다
 * @param finished 지난 7일에 끝난 일의 제목
 * @param past 지난 30일 제안 실행이 낸 카드와 지금 제어
 * @param categories 카드에 붙일 범주. 순서는 화면의 범주 표와 같고 마지막이 그 밖이다
 */
public record SuggestContext(Instant dayStart, List<String> openWorks, List<String> finished, List<PastCard> past, List<Category> categories) {


    public static final SuggestContext EMPTY = new SuggestContext(null, List.of(), List.of(), List.of(), List.of());

    public SuggestContext {
        openWorks = List.copyOf(openWorks);
        finished = List.copyOf(finished);
        past = List.copyOf(past);
        categories = List.copyOf(categories);
    }


    /**
     * 지난 제안 카드 하나다.
     *
     * @param state 지금 제어. 숨겼으면 {@code HIDDEN}, 시작했으면 {@code STARTED}, 없으면 {@code OPEN}
     */
    public record PastCard(String title, String basis, String state) {
    }

    /** 범주의 이름과 화면에 보이는 이름이다. */
    public record Category(String id, String label) {
    }
}

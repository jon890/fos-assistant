package com.bifos.assistant.proactive.check.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

/**
 * 비서 제안 실행 한 번의 입력 재료다(docs/features/agent/task-catalog/design.md 의 「제안 실행(PR3)」 의 「입력」). {@code taskcatalog} 가 모아 넘긴다.
 * {@code proactive} 는 {@code task}, {@code finishedwork}, {@code usecase} 보다 아래층이라 직접 읽지 않는다.
 *
 * @param dayStart 그날 제안 하루가 시작한 때(서비스 시간대 04:00). 여는 자리의 잠금 안에서 그날 줄이 있는지 이 시각부터 본다
 * @param openWorks 이어서 하기에 있는 일의 이름 후보. 같은 일을 새 제안으로 내지 않게 한다
 * @param finished 지난 7일에 끝난 일의 제목
 * @param past 지난 30일 제안 실행이 낸 카드와 지금 제어. 예약 카드는 넣지 않는다
 * @param categories 카드에 붙일 범주. 순서는 화면의 범주 표와 같고 마지막이 그 밖이다
 * @param repeats 예약 카드의 재료. 예약 카드를 고르지 않는 실행이면 {@link Repeats#NONE}
 * @param services 기본 비서가 연결 도구로 직접 읽을 서비스의 이름. 비어 있으면 연결 서비스를 읽지 않는다
 */
public record SuggestContext(Instant dayStart, List<String> openWorks, List<String> finished, List<PastCard> past, List<Category> categories,
    Repeats repeats, List<String> services) {


    public static final SuggestContext EMPTY = new SuggestContext(null, List.of(), List.of(), List.of(), List.of(), Repeats.NONE, List.of());

    public SuggestContext {
        openWorks = List.copyOf(openWorks);
        finished = List.copyOf(finished);
        past = List.copyOf(past);
        categories = List.copyOf(categories);
        services = List.copyOf(services);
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

    /**
     * 되풀이한 부탁의 예약 카드를 고를 재료다(docs/features/proactive/repeat-schedule/design.md 의 「입력」). 셋은 함께 있거나 함께 없다.
     *
     * @param asks 최근 30일에 사람이 보낸 부탁. 최근 것부터다. 비어 있으면 예약 카드를 고르지 않는다
     * @param tasks 지우지 않은 반복 예약 작업과 켜진 아침 브리핑
     * @param resting 사용자가 숨겨 쉬는 예약 카드
     */
    public record Repeats(List<Ask> asks, List<RepeatTask> tasks, List<RestingCard> resting) {


        public static final Repeats NONE = new Repeats(List.of(), List.of(), List.of());

        public Repeats {
            asks = List.copyOf(asks);
            tasks = List.copyOf(tasks);
            resting = List.copyOf(resting);
        }


        public boolean present() {
            return !asks.isEmpty();
        }


        /** 이 번호들이 가리키는 부탁의 메시지 번호다. 입력에 없던 번호와 겹친 번호는 빠지고 오래된 순서다. */
        public List<Long> messageIds(List<String> numbers) {
            return IntStream.range(0, asks.size())
                .filter(index -> numbers.contains(number(index)))
                .mapToObj(index -> asks.get(index).messageId())
                .distinct()
                .sorted()
                .toList();
        }


        /** 그 자리의 부탁을 이번 실행에서만 부르는 번호다. {@code a1} 부터다. */
        public static String number(int index) {
            return "a" + (index + 1);
        }
    }

    /**
     * 사람이 보내 비서의 답을 연 부탁 하나다.
     *
     * @param text 빈칸을 줄이고 자른 글
     */
    public record Ask(Long messageId, Instant at, String text) {
    }


    /** 반복 예약 작업 하나다. */
    public record RepeatTask(String title, String cron, boolean paused) {
    }

    /** 쉬는 예약 카드 하나와 쉬는 끝이다. */
    public record RestingCard(String title, Instant until) {
    }
}

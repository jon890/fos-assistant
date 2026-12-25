package com.bifos.assistant.proactive.check.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

/**
 * 비서 제안 실행 한 번의 입력 재료다(docs/features/agent/task-catalog/design.md 의 「제안 실행(PR3)」 의 「입력」). {@code taskcatalog} 가 모아 넘긴다.
 * {@code proactive} 는 {@code task}, {@code finishedwork}, {@code usecase} 보다 아래층이라 직접 읽지 않는다.
 *
 * @param dayStart 그날 제안 하루가 시작한 때(서비스 시간대 04:00). 여는 자리의 잠금 안에서 그날 줄이 있는지 이 시각부터 본다
 * @param entrusted 이미 맡긴 일의 제목. 같은 일을 새 제안으로 내지 않게 한다
 * @param finished 최근 30일에 끝난 일의 제목과 끝난 날. 실패했거나 그만둔 일은 그렇게 적는다
 * @param past 지난 30일 제안 실행이 낸 카드와 지금 제어. 예약 카드는 쉬는 예약 제안에 따로 있어 빼 달라고 한 것만 넣는다
 * @param pastComplete 지난 제안 줄을 모두 읽었는가. 거짓이면 숨기거나 시작한 카드가 {@code past} 에 빠져 있을 수 있다
 * @param categories 카드에 붙일 범주. 순서는 화면의 범주 표와 같고 마지막이 그 밖이다
 * @param asks 최근 30일에 본인이 대화에서 보낸 부탁. 최근 것부터다
 * @param repeats 예약 카드의 재료. 예약 카드를 고르지 않는 실행이면 {@link Repeats#NONE}
 * @param services 기본 비서가 연결 도구로 직접 읽을 서비스의 이름. 비어 있으면 연결 서비스를 읽지 않는다
 */
public record SuggestContext(Instant dayStart, Entrusted entrusted, Facts<String> finished, List<PastCard> past, boolean pastComplete,
    List<Category> categories, Facts<Ask> asks, Repeats repeats, List<String> services) {


    public static final SuggestContext EMPTY = new SuggestContext(null, Entrusted.NONE, Facts.none(), List.of(), true, List.of(), Facts.none(),
        Repeats.NONE, List.of());

    public SuggestContext {
        past = List.copyOf(past);
        categories = List.copyOf(categories);
        services = List.copyOf(services);
    }


    /** 그 자리의 부탁을 이번 실행에서만 부르는 번호다. {@code a1} 부터다. */
    public static String askNumber(int index) {
        return "a" + (index + 1);
    }


    /** 이 번호들이 가리키는 부탁의 메시지 번호다. 입력에 없던 번호와 겹친 번호는 빠지고 오래된 순서다. */
    public List<Long> messageIds(List<String> numbers) {
        List<Ask> items = asks.items();
        return IntStream.range(0, items.size())
            .filter(index -> numbers.contains(askNumber(index)))
            .mapToObj(index -> items.get(index).messageId())
            .distinct()
            .sorted()
            .toList();
    }


    /**
     * 입력 구역 하나의 재료다. 읽지 못한 것과 없는 것을 나눈다. 없다고 알리면 모델이 이미 맡긴 일을 다시 낸다.
     *
     * @param readable 읽었는가. 거짓이면 {@code items} 는 비어 있다
     */
    public record Facts<T>(List<T> items, boolean readable) {

        public Facts {
            items = List.copyOf(items);
        }


        public static <T> Facts<T> of(List<T> items) {
            return new Facts<>(items, true);
        }


        public static <T> Facts<T> none() {
            return of(List.of());
        }


        public static <T> Facts<T> unread() {
            return new Facts<>(List.of(), false);
        }
    }

    /**
     * 이미 맡긴 일의 제목이다(docs/features/proactive/custom-suggestion/design.md 의 「입력」). 시작한 제안은 {@link PastCard} 의 상태로 준다.
     *
     * @param running 할 일 보드의 진행 중인 일
     * @param waiting 사람을 기다리며 멈춘 일
     * @param todos 열린 할 일
     * @param schedules 지우지 않은 예약 작업과 켜진 아침 브리핑. 멈춘 것은 멈춤으로 적는다
     */
    public record Entrusted(Facts<String> running, Facts<String> waiting, Facts<String> todos, Facts<String> schedules) {

        public static final Entrusted NONE = new Entrusted(Facts.none(), Facts.none(), Facts.none(), Facts.none());
    }

    /**
     * 지난 제안 카드 하나다.
     *
     * @param state 지금 제어. 숨겼으면 {@code HIDDEN}, 시작했으면 {@code STARTED}, 빼 달라고 했으면 {@code EXCLUDED}, 모두 아니면 화면에서 봤을 때 {@code SEEN}, 아니면 {@code UNSEEN}
     * @param excludedAt 빼 달라고 한 시각. 그 상태가 아니면 비어 있다. 언제까지 빼는지는 모델이 이 날과 사용자의 말로 정한다
     * @param repeat 예약 카드인가. 빼 달라고 한 것만 넣는다
     */
    public record PastCard(String title, String basis, String state, Instant excludedAt, boolean repeat) {
    }

    /** 범주의 이름과 화면에 보이는 이름이다. */
    public record Category(String id, String label) {
    }


    /**
     * 되풀이한 부탁의 예약 카드를 고를 재료다(docs/features/proactive/repeat-schedule/design.md 의 「입력」). 부탁은 {@link SuggestContext#asks} 를 쓴다.
     *
     * @param present 이번 실행이 예약 카드를 고르는가. 거짓이면 나머지는 비어 있다
     * @param tasks 지우지 않은 반복 예약 작업과 켜진 아침 브리핑
     * @param resting 사용자가 숨겨 쉬는 예약 카드
     */
    public record Repeats(boolean present, List<RepeatTask> tasks, List<RestingCard> resting) {


        public static final Repeats NONE = new Repeats(false, List.of(), List.of());

        public Repeats {
            tasks = List.copyOf(tasks);
            resting = List.copyOf(resting);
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

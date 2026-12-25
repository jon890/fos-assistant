package com.bifos.assistant.proactive.check.suggest.application;

import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.domain.SuggestionBasis;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 비서 제안 실행의 입력 글을 만든다. 재료는 {@link SuggestContext} 가 갖고, 지시는 {@link TaskSuggestInstructions} 가 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TaskSuggestInput {

    static final String OPENING = "맡길 일 제안 고르기를 시작한다. Control Plane 지시대로 새로 맡길 만한 일을 고른다.";
    /** 입력에 넣는 구역마다의 최대 줄 수다. */
    static final int SECTION_MAX = 30;
    /** 읽지 못한 구역에 쓰는 글이다. 지시가 이 글로 없는 것과 나눈다. */
    static final String UNREAD = "읽지 못함";
    private static final DateTimeFormatter ASKED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd E HH:mm", Locale.KOREAN);


    /**
     * 비서 제안 실행의 입력이다. 오늘 날짜와 요일, 직접 읽을 서비스, 이미 맡긴 일의 갈래, 최근 끝난 일, 지난 제안, 지난 부탁, 범주를 넣는다. 읽지 못한 구역은 「읽지 못함」 이다. 사용자 글과 모델이 쓴 값이 든 구역은 {@code <external-data>} 로
     * 감싼다(rule-55). 기억 문맥은 지시문의 Memory 구역이 준다. 예약 카드의 재료가 있으면 반복 예약 작업과 쉬는 예약 제안도 넣는다.
     */
    static String of(SuggestContext context, Instant now, ZoneId zone, String zoneName) {
        var today = now.atZone(zone).toLocalDate();
        StringBuilder input = new StringBuilder(OPENING)
            .append("\n\n오늘: ").append(today).append(' ').append(today.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.KOREAN))
            .append(" (").append(zoneName).append(')');
        if (!context.services().isEmpty()) {
            // 카탈로그의 이름이라 사용자 글이 아니다.
            input.append("\n\n직접 읽을 서비스\n").append(context.services().stream().map(name -> "- " + name).collect(Collectors.joining("\n")));
        }
        titles(input, "이미 맡긴 일: 진행 중인 일", context.entrusted().running());
        titles(input, "이미 맡긴 일: 사람을 기다리는 일", context.entrusted().waiting());
        titles(input, "이미 맡긴 일: 열린 할 일", context.entrusted().todos());
        titles(input, "이미 맡긴 일: 예약 작업", context.entrusted().schedules());
        titles(input, "최근 끝난 일", context.finished());
        past(input, context, zone);
        if (context.asks().readable()) {
            asks(input, context.asks().items(), zone);
        } else {
            unread(input, "지난 부탁");
        }
        if (context.repeats().present()) {
            repeats(input, context.repeats(), zone);
        }
        input.append("\n\n범주\n").append(context.categories().stream()
            .map(category -> "- " + category.id() + ": " + category.label())
            .collect(Collectors.joining("\n")));
        return input.toString();
    }


    private static void titles(StringBuilder input, String title, SuggestContext.Facts<String> facts) {
        if (facts.readable()) {
            whole(input, title, facts.items().stream().limit(TaskSuggestResults.TITLES_MAX).map(item -> "- " + item).toList());
            if (facts.items().size() > TaskSuggestResults.TITLES_MAX) {
                input.append("\n일부 ").append(UNREAD);
            }
        } else {
            unread(input, title);
        }
    }


    private static void unread(StringBuilder input, String title) {
        input.append("\n\n").append(title).append('\n').append(UNREAD);
    }


    /** 지난 제안이다. 지난 부탁이 근거인 카드는 이번 입력의 번호로 바꿔 보이고, 입력에 없는 부탁이거나 예약 카드면 번호를 적지 않는다. */
    private static void past(StringBuilder input, SuggestContext context, ZoneId zone) {
        List<SuggestContext.Ask> asks = context.asks().items();
        Map<String, String> shown = IntStream.range(0, asks.size()).boxed().collect(Collectors.toMap(
            index -> SuggestionBasis.ofAsk(asks.get(index).messageId()), index -> "ask:" + SuggestContext.askNumber(index), (first, second) -> first));
        List<String> lines = context.past().stream().limit(SECTION_MAX).map(card -> {
            boolean fromAsk = card.repeat() || SuggestionBasis.askNumber(card.basis()).isPresent();
            String basis = fromAsk ? shown.getOrDefault(card.basis(), "지난 부탁") : card.basis();
            return "- " + card.title() + " (근거 " + basis + ", " + pastState(card, zone) + ")";
        }).toList();
        if (context.pastComplete()) {
            whole(input, "지난 제안", lines);
            return;
        }
        if (lines.isEmpty()) {
            unread(input, "지난 제안");
            return;
        }
        whole(input, "지난 제안", lines);
        input.append("\n일부 ").append(UNREAD);
    }


    /** 지난 부탁이다. 줄 수는 재료를 모은 쪽이 정해 여기서 자르지 않는다. */
    private static void asks(StringBuilder input, List<SuggestContext.Ask> asks, ZoneId zone) {
        whole(input, "지난 부탁", IntStream.range(0, asks.size()).mapToObj(index -> {
            SuggestContext.Ask ask = asks.get(index);
            return SuggestContext.askNumber(index) + " " + ASKED_AT.format(ask.at().atZone(zone)) + " " + ask.text();
        }).toList());
    }


    /** 예약 카드의 재료 두 구역이다. 줄 수는 재료를 모은 쪽이 정해 여기서 자르지 않는다. */
    private static void repeats(StringBuilder input, SuggestContext.Repeats repeats, ZoneId zone) {
        whole(input, "반복 예약 작업", repeats.tasks().stream()
            .map(task -> "- " + task.title() + " (cron " + task.cron() + (task.paused() ? ", 멈춤)" : ")"))
            .toList());
        whole(input, "쉬는 예약 제안", repeats.resting().stream()
            .map(card -> "- " + card.title() + " (" + card.until().atZone(zone).toLocalDate() + " 까지)")
            .toList());
    }


    private static void whole(StringBuilder input, String title, List<String> lines) {
        input.append("\n\n").append(title).append('\n').append(lines.isEmpty() ? "없음" : ExternalData.wrap(String.join("\n", lines)));
    }


    /** 빼 달라고 한 제안에는 그날을 함께 적는다. 날이 없으면 모델이 "이번 달만" 처럼 기간이 지난 말도 계속 지킨다. */
    private static String pastState(SuggestContext.PastCard card, ZoneId zone) {
        return switch (card.state()) {
            case "HIDDEN" -> "사용자가 숨김";
            case "STARTED" -> "사용자가 시작함";
            case "EXCLUDED" -> "사용자가 " + card.excludedAt().atZone(zone).toLocalDate() + "에 빼 달라고 말함";
            case "SEEN" -> "보았지만 누르지 않음";
            default -> "보지 않음";
        };
    }
}

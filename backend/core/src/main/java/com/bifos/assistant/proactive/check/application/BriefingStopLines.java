package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.domain.BriefingAnswerEdit;
import com.bifos.assistant.proactive.check.domain.BriefingAnswerEdit.Item;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 브리핑 답을 저장하기 전에 멈춘 일 줄을 확인하고 빠진 줄을 보탠다(docs/features/proactive/resume-yesterday/design.md 의 「브리핑 순서 개정」).
 *
 * <p>줄의 순서는 모델이 정한다. 줄 목록에 쓴 멈춘 일은 그 자리에 두고, 모델이 빠뜨린 일만 마지막 줄 목록의 끝에 보탠다. 값이 든 블록(영수증 모양)의 멈춘
 * 일 줄은 [이어 하기] 를 그릴 수 없어 빼고 보탠다.
 *
 * <p>모델이 이미 끝났다고 본 일은 결과 블록 밖의 {@code <resume-done ids="r2 r3"/>} 한 줄로 받는다. 그 번호의 줄은 보태지 않고, 모델이 그
 * 번호로 쓴 줄도 지운다. 표시 줄은 저장하기 전에 늘 지운다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BriefingStopLines {

    static final String NEW_BLOCK_TITLE = "멈춘 일";
    static final String EMPTY_LEAD = "어제 멈춘 일이 있어요.";
    private static final String RESUME = "resume";
    private static final String VALUE = "value";
    private static final String NOTE = "note";
    /** 모델이 끝났다고 본 멈춘 일의 번호를 적는 줄이다. 닫는 태그가 붙어도 받는다. */
    private static final Pattern DONE = Pattern.compile("<resume-done\\b([^>]*?)/?>(?:\\s*</resume-done>)?");
    private static final Pattern DONE_IDS = Pattern.compile("\\bids\\s*=\\s*\"([^\"]*)\"");


    /**
     * @param output 모델의 답. 비었거나 {@code [SILENT]} 일 수 있다
     * @param stops 멈춘 일. 비지 않는다
     * @param pluginFallback 빈 답에 붙일 플러그인 줄 글. 없으면 빈 글이다
     */
    static String apply(String output, List<Stop> stops, String pluginFallback) {
        Set<String> done = doneIds(output, stops);
        List<Stop> kept = stops.stream().filter(stop -> !done.contains(stop.id())).toList();
        String answer = withoutDone(output).strip();
        if (answer.isEmpty() || ProactiveCheckResults.SILENT.equals(answer)) {
            if (kept.isEmpty()) {
                // 모델이 모든 멈춘 일을 끝났다고 봤다. 채우지 않고 빈 답과 [SILENT] 를 그대로 돌려 지금 브리핑 규칙이 정하게 한다
                return answer;
            }
            String fallback = pluginFallback == null || pluginFallback.isBlank() ? "" : "\n\n" + pluginFallback;
            return EMPTY_LEAD + "\n\n" + BriefingAnswerEdit.newBlocks(defaultLines(kept), NEW_BLOCK_TITLE) + fallback;
        }
        return placed(answer, stops, kept);
    }


    /** 모델이 표시 줄로 끝났다고 적은 번호 가운데 입력에 준 번호다. 모르는 번호는 버린다. */
    static Set<String> doneIds(String output, List<Stop> stops) {
        if (output == null || output.isBlank()) {
            return Set.of();
        }
        Set<String> known = stops.stream().map(Stop::id).collect(Collectors.toSet());
        return output.lines()
            .map(line -> DONE.matcher(AnswerBlocks.trim(line)))
            .filter(Matcher::matches)
            .map(done -> DONE_IDS.matcher(done.group(1)))
            .filter(Matcher::find)
            .flatMap(ids -> List.of(ids.group(1).split("[\\s,]+")).stream())
            .filter(known::contains)
            .collect(Collectors.toUnmodifiableSet());
    }


    /** 표시 줄을 뺀 답이다. 화면에 보이지 않게 저장하기 전에 늘 지운다. */
    private static String withoutDone(String output) {
        if (output == null) {
            return "";
        }
        return output.lines().filter(line -> !DONE.matcher(AnswerBlocks.trim(line)).matches())
            .collect(Collectors.joining("\n"));
    }


    /** 모델이 쓴 줄은 자리를 지키고, 남길 일 가운데 줄 목록에 없는 것만 끝에 보탠다. */
    private static String placed(String answer, List<Stop> all, List<Stop> kept) {
        Map<String, Stop> byId = all.stream().collect(Collectors.toMap(Stop::id, stop -> stop));
        Set<String> missing = kept.stream().map(Stop::id).collect(Collectors.toCollection(LinkedHashSet::new));
        BriefingAnswerEdit edit = new BriefingAnswerEdit(answer, item -> prepared(item, byId.get(item.get(RESUME))));
        edit.each((item, listed) -> {
            if (!byId.containsKey(item.get(RESUME))) {
                return item.without(RESUME);
            }
            // 끝났다고 본 일, 앞에서 이미 쓴 번호, 영수증 모양 블록의 줄은 지운다
            return listed && missing.remove(item.get(RESUME)) ? item : null;
        });
        return edit.finish(defaultLines(kept.stream().filter(stop -> missing.contains(stop.id())).toList()), NEW_BLOCK_TITLE);
    }


    /** 멈춘 일 줄의 값 칸을 빼고, 이름이 비었으면 정해 둔 이름과 설명을 채운다. */
    private static Item prepared(Item item, Stop stop) {
        if (stop == null) {
            return item;
        }
        Item cleared = item.without(VALUE);
        if (!cleared.unnamed()) {
            return cleared;
        }
        Item named = cleared.named(defaultName(stop));
        return named.blank(NOTE) ? named.with(NOTE, defaultNote(stop)) : named;
    }


    /** 모델이 쓰지 않은 멈춘 일의 정해 둔 줄이다. 답에 저장되므로 모델에 준 자리만 쓰고, 사이트가 밝힌 이름은 넣지 않는다. */
    static String defaultLine(Stop stop) {
        return new Item(Map.of(), "").with("emoji", "⏸").with(NOTE, defaultNote(stop)).with(RESUME, stop.id()).named(defaultName(stop)).line();
    }


    private static String defaultName(Stop stop) {
        String name = BriefingAnswerEdit.limited(stop.name(), AnswerBlocks.MAX_LABEL);
        return name.isEmpty() ? NEW_BLOCK_TITLE : name;
    }


    private static String defaultNote(Stop stop) {
        String place = stop.place() == null ? "" : stop.place().strip();
        return BriefingAnswerEdit.limited(place.isEmpty() ? "사람을 기다리다 멈췄어요" : place + "에서 멈췄어요", AnswerBlocks.MAX_NOTE);
    }


    private static List<String> defaultLines(List<Stop> stops) {
        return stops.stream().map(BriefingStopLines::defaultLine).toList();
    }
}

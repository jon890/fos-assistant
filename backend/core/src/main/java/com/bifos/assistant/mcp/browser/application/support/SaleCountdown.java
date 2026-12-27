package com.bifos.assistant.mcp.browser.application.support;

import com.bifos.assistant.browser.application.dto.PageRead;
import java.time.Duration;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 두 번 읽은 화면이 남은 시간만 줄고 그대로인지 본다(docs/features/connectors/money-screen-judgment/design.md 의 「화면이 그대로인지 비교하기」).
 *
 * <p>어느 글자가 남은 시간인지는 판단 모델이 답한다. 서버는 그 자리 말고 모두 같은지와, 그 자리의 수가 지난 시간만큼 줄었는지만 센다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SaleCountdown {
    /** 시계에 쓰는 글자다. 쉼표나 원, 개가 든 금액과 수량은 시계로 받지 않는다. */
    private static final Pattern SHAPE = Pattern.compile("\\d{1,4}(?:[:일시간분\\s]+\\d{1,4})+(?:\\s*초)?");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    /** 화면의 시계는 초 아래를 버려 실제보다 1초 덜 줄어 보일 수 있다. */
    private static final long LESS = 1;
    /** 앞 화면을 읽은 때는 재기 시작한 때보다 조금 앞선다. */
    private static final long MORE = 2;


    /** 누를 수 있는 요소의 이름에 든 글자는 고른 회차나 옵션일 수 있어 시계로 보지 않는다. */
    public static boolean chosen(PageRead read, String clock) {
        return read.elements().stream().anyMatch(element -> String.valueOf(element.get("label")).contains(clock));
    }


    /**
     * 글이 같거나, 시계 자리만 다르고 그 시계가 실제로 지난 만큼 줄었는가.
     *
     * @param clock 앞 화면에서 판단 모델이 남은 시간이라고 답한 글자. 앞 화면에 꼭 한 번 있어야 한다. 없으면 빈 글이다
     * @param least 두 번 읽은 사이에 적어도 지난 시간
     * @param most 두 번 읽은 사이에 길어야 지난 시간
     */
    public static boolean same(String before, String after, String clock, Duration least, Duration most) {
        if (before.equals(after)) {
            return true;
        }
        int at = before.indexOf(clock);
        if (!SHAPE.matcher(clock).matches() || at < 0 || at != before.lastIndexOf(clock)) {
            return false;
        }
        String head = before.substring(0, at);
        String tail = before.substring(at + clock.length());
        if (partial(head, tail) || after.length() < head.length() + tail.length() || !after.startsWith(head) || !after.endsWith(tail)) {
            return false;
        }
        String now = after.substring(head.length(), after.length() - tail.length());
        if (!SHAPE.matcher(now).matches() || !NUMBER.matcher(clock).replaceAll("0").equals(NUMBER.matcher(now).replaceAll("0"))) {
            return false;
        }
        long passed = seconds(clock) - seconds(now);
        return passed > 0 && passed >= least.toSeconds() - LESS && passed <= most.toSeconds() + MORE;
    }


    /** 더 긴 수나 시각의 일부만 답했는가. */
    private static boolean partial(String head, String tail) {
        return !head.isEmpty() && joins(head.charAt(head.length() - 1)) || !tail.isEmpty() && joins(tail.charAt(0));
    }


    private static boolean joins(char next) {
        return Character.isDigit(next) || next == ':' || next == ',' || next == '.';
    }


    /** 뒤에서부터 초, 분, 시로 센다. 자릿수가 바뀌지 않는 짧은 사이의 차만 쓰므로 날 수를 60 으로 세어도 된다. */
    private static long seconds(String clock) {
        return NUMBER.matcher(clock).results().mapToLong(found -> Long.parseLong(found.group())).reduce(0, (sum, part) -> sum * 60 + part);
    }
}

package com.bifos.assistant.runtime.domain;

import java.util.ArrayDeque;
import java.util.Deque;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 앞부분만 남은 JSON 글을 읽을 수 있게 닫는다. 셸 명령 인자처럼 64 KiB 에서 잘려 온 글을 {@link ToolDetailRedactor} 의 JSON 가림에 넘기려고 쓴다.
 * 손상된 JSON 은 가림이 통째로 가리므로, 닫지 않으면 잘린 원문의 앞부분이 모두 사라진다.
 *
 * <p>열린 문자열은 따옴표로 닫고, 끝에 걸린 빈 자리(이름 뒤의 {@code :}, 끝의 {@code ,})는 {@code null} 로 채우거나 지운 뒤 열린 괄호를 차례로 닫는다.
 * 숫자나 {@code true} 같은 값의 중간에서 잘린 글은 닫아도 읽히지 않는다. 그때는 가림이 통째로 가린다.
 *
 * <p>잘린 문자열 값 안에 셸 따옴표가 열린 채 끝나면 그 따옴표부터 끝까지를 가린다. {@code password='a b} 처럼 공백이 든 비밀값 중간에서 잘리면
 * 가림이 닫는 따옴표를 찾지 못해 첫 낱말만 가리기 때문이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TruncatedJson {

    /** 열린 따옴표부터 가린 자리에 넣는 글이다. {@link ToolDetailRedactor} 의 가림 글과 같다. */
    static final String HIDDEN = "[가림]";


    /** @return 닫은 글. JSON 객체나 배열로 시작하지 않으면 받은 글 그대로다 */
    public static String close(String head) {
        String stripped = head.stripLeading();
        if (!stripped.startsWith("{") && !stripped.startsWith("[")) {
            return head;
        }
        Deque<Character> open = new ArrayDeque<>();
        boolean inString = false;
        boolean escaped = false;
        int stringStart = -1;
        for (int i = 0; i < head.length(); i++) {
            char c = head.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
                stringStart = i + 1;
            } else if (c == '{' || c == '[') {
                open.push(c);
            } else if ((c == '}' || c == ']') && !open.isEmpty()) {
                open.pop();
            }
        }
        StringBuilder closed = new StringBuilder(head);
        if (inString) {
            int quote = openShellQuote(head, stringStart);
            if (quote >= 0) {
                closed.setLength(quote);
                closed.append(HIDDEN);
                escaped = false;
            }
            if (escaped) {
                // 이스케이프 글자만 남고 잘렸다. 반쪽 이스케이프를 뺀다
                closed.setLength(closed.length() - 1);
            }
            closed.append('"');
            if (!open.isEmpty() && open.peek() == '{' && expectsColon(closed)) {
                // 객체의 이름에서 잘렸다. 값을 채운다
                closed.append(":null");
            }
        }
        trimDangling(closed);
        while (!open.isEmpty()) {
            closed.append(open.pop() == '{' ? '}' : ']');
        }
        return closed.toString();
    }


    /**
     * 잘린 JSON 문자열 값 안에서 닫히지 않은 셸 따옴표의 자리다. 작은따옴표 안의 큰따옴표와 그 반대는 글자로 본다. JSON 안의 큰따옴표는
     * {@code \"} 로 들어 있다.
     *
     * @return 열린 따옴표의 자리. 없으면 -1
     */
    private static int openShellQuote(String head, int from) {
        int single = -1;
        int dbl = -1;
        int i = from;
        while (i < head.length()) {
            char c = head.charAt(i);
            if (c == '\\' && i + 1 < head.length()) {
                if (head.charAt(i + 1) == '"' && single < 0) {
                    dbl = dbl < 0 ? i : -1;
                }
                i += 2;
                continue;
            }
            if (c == '\'' && dbl < 0) {
                single = single < 0 ? i : -1;
            }
            i++;
        }
        return single >= 0 ? single : dbl;
    }


    /** 방금 닫은 문자열이 객체의 이름 자리인가. 그 문자열 앞의 의미 있는 글자가 여는 중괄호나 쉼표다. */
    private static boolean expectsColon(StringBuilder closed) {
        int end = closed.length() - 1;
        int start = end - 1;
        while (start >= 0) {
            char c = closed.charAt(start);
            if (c == '"' && !escapedQuote(closed, start)) {
                break;
            }
            start--;
        }
        int before = start - 1;
        while (before >= 0 && Character.isWhitespace(closed.charAt(before))) {
            before--;
        }
        return before >= 0 && (closed.charAt(before) == '{' || closed.charAt(before) == ',');
    }


    private static boolean escapedQuote(StringBuilder text, int quote) {
        int slashes = 0;
        for (int i = quote - 1; i >= 0 && text.charAt(i) == '\\'; i--) {
            slashes++;
        }
        return slashes % 2 == 1;
    }


    /** 끝의 공백과 {@code ,} 를 지우고, 끝이 {@code :} 면 {@code null} 을 채운다. */
    private static void trimDangling(StringBuilder closed) {
        int end = closed.length();
        while (end > 0 && Character.isWhitespace(closed.charAt(end - 1))) {
            end--;
        }
        closed.setLength(end);
        if (end > 0 && closed.charAt(end - 1) == ',') {
            closed.setLength(end - 1);
        } else if (end > 0 && closed.charAt(end - 1) == ':') {
            closed.append("null");
        }
    }
}

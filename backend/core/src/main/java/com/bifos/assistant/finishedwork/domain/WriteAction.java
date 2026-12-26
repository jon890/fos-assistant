package com.bifos.assistant.finishedwork.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 작업 기록의 요약(「가계부에서 지출 기록 수정을 했다」)에서 한 동작의 이름(「지출 기록 수정」)을 꺼낸다. 작업 기록에는 동작 이름 칸이 없다. 대상은 줄에 따로 보이므로 뺀다
 * (todo-screen 설계 「펼친 내용(PR1)」).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WriteAction {
    private static final Pattern AT = Pattern.compile("^ ?에서 ");
    private static final Pattern DID = Pattern.compile("^(.+?)(?:을\\(를\\)|을|를) 했다$");


    /** @return 동작 이름. 요약의 꼴이 다르면 대상만 빼거나 그대로 둔다 */
    public static String of(String target, String summary) {
        String action = summary;
        if (target != null && summary.startsWith(target)) {
            Matcher at = AT.matcher(summary.substring(target.length()));
            if (at.find()) {
                action = summary.substring(target.length() + at.end());
            }
        }
        Matcher did = DID.matcher(action);
        return did.matches() ? did.group(1) : action;
    }
}

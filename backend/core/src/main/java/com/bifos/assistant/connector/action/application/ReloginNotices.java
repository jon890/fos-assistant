package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.ReloginTry;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 다시 로그인과 바로 로그인의 시도와 끝을 대화에 남길 알림 줄로 만든다(docs/features/browser/in-chat-login/design.md 의 「PR9 저장한 방식으로 바로
 * 로그인」, 스펙 REQ26, DECISION79). {@code browser.login} 은 시도 목록만 돌려주고, 알림 줄은 부르는 쪽이 이 글로 남긴다. 글에는 사이트와 제공자의 이름만
 * 넣고 값과 주소는 넣지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ReloginNotices {
    private final LoginSiteDisplays displays;


    /**
     * 시도 차례대로 남길 알림 줄이다. 다음 방식으로 넘어간 시도마다 한 줄, 끝났으면 끝 한 줄이다. 끝나지 않고 카드로 간 결과도 넘어간 시도의 줄은 남긴다.
     * 사이트 자체 아이디로 끝났으면 지금 글("저장한 로그인으로 ○○에 다시 로그인했어요.")이고, 제공자로 끝났으면 "○○ 계정으로 △△에 로그인했어요." 다.
     */
    public List<String> lines(Long userId, Relogin result) {
        return lines(userId, result, false);
    }


    /**
     * {@link #lines(Long, Relogin)} 와 같고, {@code first} 면 사이트 자체 아이디로 끝난 줄을 "저장한 로그인으로 ○○에 로그인했어요." 로 쓴다. 비서가 로그인
     * 주소로 알려 끊기기 전에 로그인한 때다(in-chat-login 설계 「PR10 저장한 로그인 먼저」).
     */
    public List<String> lines(Long userId, Relogin result, boolean first) {
        String host = result.tab() != null ? result.tab().loginHost() : result.progress() != null ? result.progress().loginHost() : null;
        String siteName = host == null ? displays.name(userId, result.site()) : displays.name(result.site(), host);
        List<ReloginTry> tries = result.tries();
        List<String> lines = new ArrayList<>();
        for (int i = 0; i + 1 < tries.size(); i++) {
            if (tries.get(i).result() == ReloginTry.Result.NEXT) {
                lines.add(with(name(tries.get(i), siteName), "으로", "로") + " 로그인하지 못해 "
                    + with(name(tries.get(i + 1), siteName), "으로", "로") + " 다시 해 볼게요.");
            }
        }
        if (result.done()) {
            ReloginTry last = tries.isEmpty() ? null : tries.getLast();
            lines.add(last == null || last.provider() == null ? "저장한 로그인으로 " + siteName + (first ? "에 로그인했어요." : "에 다시 로그인했어요.")
                : last.providerName() + " 계정으로 " + siteName + "에 로그인했어요.");
        }
        return lines;
    }


    /** 대화에 남기는 로그인 알림의 공용 사이트 이름이다. 그 사용자의 저장한 로그인 호스트로 고른다. */
    public String siteName(Long userId, String site) {
        return displays.name(userId, site);
    }


    /** 그 시도의 방식 이름이다. 사이트 자체 아이디는 "○○ 아이디" 다. */
    private static String name(ReloginTry each, String siteName) {
        return each.provider() == null ? siteName + " 아이디" : each.providerName();
    }


    /** 받침에 맞춘 조사를 붙인다. 받침이 있으면 {@code withFinal}, 없거나 ㄹ 받침이거나 한글이 아니면 {@code withoutFinal} 이다. */
    static String with(String word, String withFinal, String withoutFinal) {
        char last = word.isEmpty() ? ' ' : word.charAt(word.length() - 1);
        if (last < '가' || last > '힣') {
            return word + withoutFinal;
        }
        int jong = (last - '가') % 28;
        return word + (jong == 0 || jong == 8 ? withoutFinal : withFinal);
    }
}

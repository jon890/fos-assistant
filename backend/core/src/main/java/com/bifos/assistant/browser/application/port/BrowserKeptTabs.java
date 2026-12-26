package com.bifos.assistant.browser.application.port;

import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.domain.BrowserKey;
import java.time.Instant;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * 중계가 닫지 않을 탭인지 답한다. 사람이 풀고 있거나 이어 가기를 기다리는 탭이다(docs/features/browser/browser-cowork/spec.md 의 REQ9,
 * REQ11). 넘기기와 사람 기다림은 {@code connector} 가 갖고 {@code browser} 가 그보다 아래라 이 인터페이스를 두고 {@code connector}
 * 가 구현한다.
 */
public interface BrowserKeptTabs {

    /**
     * 그 탭을 가리키는 열린 넘기기나 살아 있는 사람 기다림이 있는가.
     *
     * @param userId 브라우저 주인
     * @param tab CDP target id
     * @param since 그 브라우저가 이번에 켜진 시각. 그 전에 생긴 넘기기의 탭은 이미 없으므로 세지 않는다
     */
    boolean kept(long userId, String tab, Instant since);


    /** 이어 가도록 넘긴 범위를 알 수 있으면 그 범위의 구매 탭과 다른 지킬 탭을 구분한다. */
    default BrowserTabProtection protection(long userId, String tab, Instant since, BrowserTabScope scope) {
        return kept(userId, tab, since) ? BrowserTabProtection.KEPT : BrowserTabProtection.FREE;
    }


    /**
     * 그 브라우저가 이번에 켜진 뒤 생긴 지킬 탭의 번호다. 그 범위에 구매를 이어 가도록 넘긴 탭은 뺀다. 브라우저 서비스에 읽지 않을 창으로 보낸다
     * (docs/features/browser/browser-service/design.md 의 「사이트 판정 순서와 응답」).
     *
     * @throws RuntimeException 읽지 못했다. 부르는 쪽은 서비스에 보내지 않고 접근을 막는다
     */
    Set<String> keptTabs(long userId, Instant since, BrowserTabScope scope);


    /**
     * 그 일이 주소로 보낸 탭이 자리를 잡았다.
     *
     * @param document 그 문서가 열린 시각({@code performance.timeOrigin}). 문서마다 다르다
     */
    default void settled(BrowserKey browserKey, String tab, String url, double document) {
    }


    /**
     * 지키는 탭이지만 그 일이 새로 연 문서만은 읽어도 되면 그 문서가 열린 시각이다. 로그인 카드의 자리를 넘겨받은 답이 새 로그인 화면의 코드를 읽을 때다. 그 밖의 문서는 사람이
     * 적어 둔 값이 있을 수 있어 읽은 결과를 버린다.
     */
    default OptionalDouble openedDocument(BrowserKey browserKey, String tab, Instant since) {
        return OptionalDouble.empty();
    }
}

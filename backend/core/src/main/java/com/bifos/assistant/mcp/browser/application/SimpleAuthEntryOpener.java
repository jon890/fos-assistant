package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserEntryPress;
import com.bifos.assistant.browser.application.dto.EntryPress;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthEntry;
import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthEntryChecked;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 확인을 지난 간편인증 여는 항목을 서버가 한 번 대신 누르게 한다(docs/features/connectors/chat-service-connection/design.md 의 「PR8c 여는 항목 대신
 * 누르기」).
 *
 * <p>한 문서에서 한 번만 누르고, 화면을 새로 열었으면 다시 누를 수 있다({@link SimpleAuthEntries#reserve}). 누르기 전에 그 탭에서 누르기를 잡아 동시에 온 요청 가운데 하나만 누르고, 누르지 못한 길에서는 잡은 것을 놓아 기억을 남기지 않는다.
 * 눌렸을 수 있으면 기억을 두어 다시 누르지 않는다. 눌러서 열렸다고 판정한 항목의 서명만 인증 탭에서 같은 화면을 다시 만들 때 쓴다. CDP 와 브라우저 서비스를 부르므로 트랜잭션 밖에서
 * 부른다.
 */
@Service
@RequiredArgsConstructor
public class SimpleAuthEntryOpener {

    private final SimpleAuthScreens screens;
    private final SimpleAuthEntries entries;
    private final BrowserEntryPress press;


    /**
     * @param checked {@link SimpleAuthEntryCheck} 가 받은 화면과 요소
     * @return 누른 결과. 이 문서에서 이미 눌렀거나 그 항목의 서명을 읽지 못했으면 누르지 않고 {@link EntryPress#NOT_PRESSED} 다
     */
    public EntryPress open(BrowserKey browserKey, SimpleAuthEntryChecked checked) {
        String tab = checked.seen().tabId();
        Optional<SimpleAuthEntry> entry = screens.entry(browserKey, tab, checked.ref());
        if (entry.isEmpty() || !entries.reserve(browserKey, tab, entry.get().url(), checked.seen().documentOpened(), entry.get().target())) {
            return EntryPress.NOT_PRESSED;
        }
        EntryPress result = EntryPress.UNSURE;
        try {
            result = press.press(browserKey, checked.seen(), checked.target(), checked.site(), checked.ownedSites(), checked.inside());
            if (result == EntryPress.OPENED) {
                // 열렸다고 판정한 항목만 인증 탭에서 다시 누를 수 있다. 경계를 벗어났거나 결과를 모르면 다시 누르지 않는 기억만 남는다
                entries.confirm(browserKey, tab);
            }
            return result;
        } finally {
            if (!result.mayHavePressed()) {
                entries.release(browserKey, tab);
            }
        }
    }
}

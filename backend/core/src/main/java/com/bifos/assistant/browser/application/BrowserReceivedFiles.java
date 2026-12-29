package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserFileLink;
import com.bifos.assistant.browser.domain.BrowserFileLink.Latest;
import com.bifos.assistant.browser.domain.BrowserFileLink.ReceivedFile;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 그 사용자의 켜진 브라우저가 받은 파일을 넘겨받는다. 꺼져 있으면 켜지 않는다. 끌 때 임시 파일도 사라져 켜도 받은 파일이 없다.
 *
 * <p>{@code conversationId} 는 파일을 저장할 대화다. 부르는 쪽이 서버의 실행 행에서 꺼낸다. 그 대화가 받은 파일만 보이고 읽히고 지워진다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserReceivedFiles {

    private final BrowserTabControl tabs;
    private final BrowserUsage usage;
    private final BrowserFileLink files;


    /** 가장 최근에 받은 파일이다. 브라우저가 꺼져 있으면 받은 파일이 없는 것과 같다. */
    public Latest latest(BrowserKey browserKey, Long conversationId) {
        return using(browserKey, conversationId, files::latest).orElseGet(Latest::none);
    }


    /** 비서가 이름으로 고른 파일이다. 브라우저가 꺼져 있거나 그 이름의 파일이 없으면 받은 파일이 없는 것과 같다. */
    public Latest named(BrowserKey browserKey, Long conversationId, String name) {
        return using(browserKey, conversationId, target -> files.named(target, name)).orElseGet(Latest::none);
    }


    /**
     * 파일 전체를 읽는다.
     *
     * @throws IllegalStateException 그사이 브라우저가 꺼졌거나 파일이 바뀌었거나 서비스에 닿지 못했다
     */
    public byte[] read(BrowserKey browserKey, Long conversationId, ReceivedFile file) {
        return using(browserKey, conversationId, target -> files.read(target, file)).orElseThrow(() -> new IllegalStateException("browser stopped"));
    }


    /** 임시 파일을 지운다. 실패해도 저장한 결과를 바꾸지 않는다. 남은 파일은 브라우저 서비스가 시간이 지나면 지운다. */
    public void remove(BrowserKey browserKey, Long conversationId, ReceivedFile file) {
        try {
            using(browserKey, conversationId, target -> files.remove(target, file));
        } catch (RuntimeException ex) {
            log.warn("browser received file removal failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private <T> Optional<T> using(BrowserKey browserKey, Long conversationId, Function<Target, BrowserFileLink.Reply<T>> action) {
        return tabs.running(browserKey).map(browser -> {
            try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
                return switch (action.apply(browser.target().of(conversationId))) {
                    case BrowserFileLink.Done<T> done -> done.value();
                    case BrowserFileLink.Unsupported<T> unsupported -> throw new IllegalStateException("browser files unsupported");
                };
            }
        });
    }
}

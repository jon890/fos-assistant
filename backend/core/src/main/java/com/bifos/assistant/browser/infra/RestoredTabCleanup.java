package com.bifos.assistant.browser.infra;

import com.bifos.assistant.browser.application.port.BrowserStartupTabs;
import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 켠 직후 빈 탭 하나만 남기고 복원된 탭을 닫는다(docs/features/browser/user-browser/flow.md 의 「켠 직후 복원된 탭 정리」).
 *
 * <p>프로필은 로그인을 다음 기동으로 잇기 위해 「이전 세션 이어서 열기」 를 켜 둔다. 그 설정은 지난 탭도 모두 되살려, 2026-12-08 운영에서 다시 켤 때마다
 * 예전 탭 수십 개가 렌더러를 띄우며 컨테이너의 프로세스 수 한도를 채웠다. 쿠키는 탭과 따로 남으므로 탭만 닫는다.
 *
 * <p>CDP 탭 번호는 Chrome 프로세스마다 새로 매겨진다. 그래서 켠 직후의 탭은 모두 복원된 탭이고 서버가 추적하던 탭(넘긴 탭, 로그인 탭)이 아니다.
 * 복원이 CDP 가 답한 뒤에도 이어질 수 있어 {@link #ROUND_GAP} 간격으로 {@link #ROUNDS} 번 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RestoredTabCleanup implements BrowserStartupTabs {

    /** 남길 빈 탭의 주소다. 이미지가 Chromium 을 이 주소로 띄운다. */
    static final String BLANK = "about:blank";
    /** 탭 목록을 보는 횟수다. */
    static final int ROUNDS = 3;
    /** 목록을 다시 보기 전에 쉬는 시간이다. */
    static final Duration ROUND_GAP = Duration.ofMillis(500);

    private final CdpTargets targets;
    /** 다시 보기 전에 쉬는 함수다. 테스트가 바꿔 끼운다. */
    Consumer<Duration> pause = RestoredTabCleanup::sleep;


    /** 실패는 종류만 경고 로그에 남긴다. 탭 주소와 제목은 남기지 않는다. */
    @Override
    public void trim(Long browserId, URI cdp) {
        int closed = 0;
        try {
            for (int round = 0; round < ROUNDS; round++) {
                if (round > 0) {
                    pause.accept(ROUND_GAP);
                }
                closed += trimOnce(cdp);
            }
        } catch (RuntimeException ex) {
            log.warn("user browser restored tab cleanup failed id={} kind={} {}", browserId, ex.getClass().getSimpleName(), CdpFailure.describe(ex));
        }
        if (closed > 0) {
            log.info("user browser restored tabs closed id={} count={}", browserId, closed);
        }
    }


    private int trimOnce(URI cdp) {
        List<CdpTarget> pages = targets.list(cdp);
        String keep = pages.stream()
            .filter(page -> BLANK.equals(page.url()))
            .map(CdpTarget::id)
            .findFirst()
            .orElseGet(() -> targets.create(cdp, BLANK).id());
        int closed = 0;
        for (CdpTarget page : pages) {
            if (!page.id().equals(keep)) {
                targets.close(cdp, page.id());
                closed++;
            }
        }
        return closed;
    }


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while closing restored tabs", ex);
        }
    }
}

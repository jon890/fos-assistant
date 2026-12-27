package com.bifos.assistant.task.application;

import com.bifos.assistant.proactive.check.application.port.BriefingWebServices.ResumeScope;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import com.bifos.assistant.connector.handoff.application.port.ContinuedRoots;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Web;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.task.config.BriefingWebProperties;
import com.bifos.assistant.task.domain.BriefingWebService;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.BriefingItems;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 브리핑의 웹 서비스를 더하고 바꾸고 지우며, 브라우저 범위 판정과 브리핑 끝 처리에 내준다(docs/features/proactive/briefing-personalization/design.md 의
 * 「웹 서비스 항목」, 「브리핑 트리의 브라우저 경계」, 「로그인 줄과 이어 하기」).
 *
 * <p>쓰기는 요청자의 브리핑 줄만 다룬다. 줄이 있게 하는 것은 부르는 쪽({@code BriefingSchedules.requireBriefing})이 먼저 한다. 저장한 로그인도 요청자의
 * 줄에서만 찾아 다른 사용자의 로그인으로 항목을 만들지 못한다(스펙 DECISION10). 주소는 더할 때 검사해, 내 브라우저가 열지 않는 주소가 브리핑에서 날마다 실패하지
 * 않게 한다(스펙 DECISION36). 같은 주소를 두 번 더하는 것은 막지 않는다. 사이트마다 다른 규칙은 없고 등록 도메인은 사용자가 준 주소에서 계산한다.
 *
 * <p>웹 서비스는 브리핑 줄의 봉인 칸에, [이어 하기] 읽기 turn 의 루트 실행은 그 브리핑 줄의 짚은 일 기록({@code resume_items}) 웹 항목에 있다. 어느 루트
 * 실행의 범위가 어느 서비스인지는 그 기록에서 찾으므로 Control Plane 이 다시 떠도 같은 답을 얻는다. 루트 실행은 줄을 잠근 전용 update 로 더한다(rule-68).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BriefingWebReads implements BriefingWebServices, ContinuedRoots {

    /** 웹 항목을 찾아볼 브리핑 줄의 폭이다. [이어 하기] 를 받는 나이 상한의 두 배라, 받은 읽기 turn 과 그 뒤에 이어 가는 turn 이 이 폭 안에 있다. */
    static final Duration SCAN = Duration.ofDays(14);
    /**
     * [이어 하기] 를 받는 브리핑 답의 나이 상한이다. 찾는 폭보다 짧게 둬, 받은 읽기 turn 과 그 로그인 카드 뒤에 이어 가는 turn 의 범위를 찾는 폭 안에서 찾는다.
     */
    static final Duration RESUME_AGE = Duration.ofDays(7);
    private static final int UNRECORDED_MAX = 1_000;
    /** 「무엇을 읽을지」 의 상한이다. 앞뒤 빈칸을 뺀 글자 수다(설계 DECISION12). */
    static final int READ_MAX = BriefingItems.GUIDE_MAX;
    /** 주소의 상한이다. 브라우저 도구가 받는 주소 상한(McpBrowserTabTools.MAX_URL)과 같다. 더 긴 주소는 등록돼도 브리핑이 열지 못한다. */
    static final int URL_MAX = 2_000;

    private final TaskRepository tasks;
    private final BriefingItems items;
    private final ProactiveCheckRepository checks;
    private final LiveProperties<BriefingWebProperties> webLimits;
    private final TransactionTemplate transactions;
    private final SavedLogins savedLogins;
    private final ConnectorSiteOwners siteOwners;
    private final Clock clock;
    /** 항목에 적지 못한 읽기 turn 의 루트 실행이다. 메모리에만 있어 다시 뜨면 비어 있다. */
    private final Set<Long> unrecorded = ConcurrentHashMap.newKeySet();


    /** 그 사용자의 켜진 웹 서비스다. 발화가 입력에 넣는 것과 같은 조건이다. */
    @Override
    public List<Web> enabled(Long userId) {
        return services(userId).stream().filter(BriefingWebService::enabled).map(BriefingTargets::web).toList();
    }


    @Override
    public Optional<ResumeScope> resumed(Long userId, Long rootExecutionId) {
        if (unrecorded.contains(rootExecutionId)) {
            return Optional.of(new ResumeScope(List.of()));
        }
        // 대기 글을 한 turn 으로 합치면 로그인 줄 여럿이 같은 루트 실행을 갖는다. 그 turn 은 누른 서비스 모두를 읽는다
        List<String> webIds = recent(userId).stream()
            .flatMap(check -> check.resumeItems().items().stream())
            .filter(item -> item.web() != null && item.runExecutionIds().contains(rootExecutionId))
            .map(item -> item.web())
            .distinct()
            .toList();
        if (webIds.isEmpty()) {
            return Optional.empty();
        }
        // 그사이 지웠거나 끈 서비스도 범위는 그대로이고 서비스만 뺀다. 읽기 turn 이 보통 대화의 권한으로 풀리지 않는다
        return Optional.of(new ResumeScope(webIds.stream()
            .flatMap(webId -> service(userId, webId).filter(BriefingWebService::enabled).map(BriefingTargets::web).stream())
            .toList()));
    }


    @Override
    public void unknown(Long rootId) {
        unrecorded(rootId);
    }


    /**
     * 읽기 turn 의 루트 실행을 항목에 적지 못했다. 그 실행의 브라우저 도구를 모두 거절하게 한다. 메모리에만 둔다. Control Plane 이 다시 뜬 뒤에도 그 실행이
     * Hermes 에서 이어 돌면 이 표시가 없어 범위 없는 보통 대화로 돈다(설계 「로그인 줄과 이어 하기(PR3)」 의 남은 경우).
     */
    void unrecorded(Long rootExecutionId) {
        if (rootExecutionId == null) {
            return;
        }
        if (unrecorded.size() >= UNRECORDED_MAX) {
            unrecorded.clear();
        }
        unrecorded.add(rootExecutionId);
    }


    @Override
    public void readAgain(Long userId, String webId) {
        items.markLoginRequired(userId, Map.of(webId, false));
    }


    @Override
    public void markLogin(Long userId, Map<String, Boolean> loginRequired) {
        items.markLoginRequired(userId, loginRequired);
    }


    @Override
    public Limits limits() {
        BriefingWebProperties limits = webLimits.current();
        return new Limits(limits.readLimit(), limits.capacityWait());
    }


    /** 그 사용자의 그 웹 서비스다. 지웠으면 비어 있다. */
    Optional<BriefingWebService> service(Long userId, String webId) {
        return services(userId).stream().filter(service -> service.id().equals(webId)).findFirst();
    }


    /** 그 사용자가 브리핑에 적은 전체 지침이다. 없으면 null 이다. */
    String userGuide(Long userId) {
        return tasks.findFirstByOwnerUserIdAndKind(userId, TaskKind.BRIEFING).map(BriefingSchedules::userGuide).orElse(null);
    }


    /**
     * 웹 항목의 읽기 turn 이 열렸다. 그 turn 의 루트 실행을 항목에 더하고 바로 커밋한다. Hermes 로 보내기 전에 부른다. 적지 못하면 그 실행의 브라우저 도구를
     * 모두 거절하게 한다. 범위 없이 보통 대화의 권한으로 도는 것보다 읽지 못하는 쪽이 안전하다.
     *
     * @param checkId 그 항목이 든 브리핑 줄
     */
    void started(Long checkId, String itemId, Long rootExecutionId) {
        try {
            boolean recorded = Boolean.TRUE.equals(transactions.execute(status -> checks.findLockedById(checkId)
                .filter(check -> check.resumeItems() != null)
                .filter(check -> check.resumeItems().item(itemId).filter(item -> item.web() != null).isPresent())
                .map(check -> {
                    checks.recordResumeItems(check.id(), check.resumeItems().withItem(itemId, item -> item.withRun(rootExecutionId)));
                    return true;
                })
                .orElse(false)));
            if (!recorded) {
                unrecorded(rootExecutionId);
            }
        } catch (RuntimeException ex) {
            log.warn("웹 서비스 읽기 turn 의 실행을 적지 못했다 checkId={} kind={}", checkId, ex.getClass().getSimpleName());
            unrecorded(rootExecutionId);
        }
    }


    @Override
    public void continued(Long userId, Long previousRootId, Long rootId) {
        if (previousRootId == null || rootId == null) {
            return;
        }
        try {
            if (unrecorded.contains(previousRootId)) {
                unrecorded(rootId);
                return;
            }
            // 한 turn 으로 합쳐진 읽기 turn 은 로그인 줄 여럿이 같은 앞 실행을 갖는다. 모두 이어 간다
            for (ProactiveCheck check : recent(userId)) {
                check.resumeItems().items().stream()
                    .filter(item -> item.web() != null && item.runExecutionIds().contains(previousRootId))
                    .forEach(item -> started(check.id(), item.id(), rootId));
            }
        } catch (RuntimeException ex) {
            // 앞 실행이 읽기 turn 이었는지 알 수 없다. 이어 가는 turn 의 브라우저 도구를 막는다
            log.warn("이어 가는 turn 을 웹 항목에 더하지 못했다 userId={} kind={}", userId, ex.getClass().getSimpleName());
            unrecorded(rootId);
        }
    }


    private List<ProactiveCheck> recent(Long userId) {
        Instant since = clock.instant().minus(SCAN);
        return checks.findByUserIdAndTriggerAndStartedAtAfterAndResumeItemsIsNotNull(userId, CheckTrigger.BRIEFING, since);
    }


    private List<BriefingWebService> services(Long userId) {
        return tasks.findFirstByOwnerUserIdAndKind(userId, TaskKind.BRIEFING).flatMap(items::webServices).orElseGet(List::of);
    }


    /**
     * 웹 서비스 하나를 더한다. 검사 순서는 읽을 것, 저장한 로그인, 주소, 사이트와 주소의 짝이다.
     *
     * @param site 요청자의 저장한 로그인 사이트. 없으면 null
     * @param url 바로 열 주소. 없으면 {@code site} 의 첫 화면이다
     */
    public void add(CurrentUser user, String site, String url, String read) {
        String reading = readText(read);
        String savedSite = blankToNull(site) == null ? null : LoginSites.key(site);
        if (savedSite != null && !savedLogins.listed(user.id(), savedSite)) {
            throw new ApiException(ErrorCode.SAVED_LOGIN_NOT_FOUND, "saved login not found");
        }
        String address = blankToNull(url);
        if (address == null && savedSite == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "a briefing web service needs a saved login site or an address");
        }
        address = address == null ? "https://" + savedSite + "/" : address;
        if (address.length() > URL_MAX) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the address is longer than " + URL_MAX + " characters");
        }
        String registered = registeredSite(user, address);
        if (savedSite != null && !savedSite.equals(registered)) {
            throw new ApiException(ErrorCode.BRIEFING_WEB_SITE_MISMATCH, "the address is not on the saved login site");
        }
        // 이름은 저장한 로그인 목록이 보이는 사이트 이름이고 이름표가 없으면 등록 도메인이다(스펙 DECISION23)
        items.addWebService(user.id(), LoginSites.name(registered), address, registered, reading, clock.instant());
    }


    /** 켜짐이나 읽을 것을 바꾼다. null 인 칸은 그대로 둔다. */
    public void update(CurrentUser user, String id, Boolean enabled, String read) {
        String reading = read == null ? null : readText(read);
        items.updateWebService(user.id(), id, enabled, reading);
    }


    public void delete(CurrentUser user, String id) {
        items.deleteWebService(user.id(), id);
    }


    /** 주소를 검사하고 그 등록 도메인을 돌려준다. 내 브라우저의 지금 경계(공개 웹 주소, 플러그인이 맡는 사이트, OAuth 승인 요청)를 그대로 쓴다. */
    private String registeredSite(CurrentUser user, String address) {
        URI uri;
        try {
            uri = URI.create(address);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.BRIEFING_WEB_NOT_PUBLIC, "the address is not a public web address");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new ApiException(ErrorCode.BRIEFING_WEB_NOT_HTTPS, "only https addresses can be added");
        }
        if (BrowserTabControl.nonPublicAddress(address) || OAuthRequests.authorize(address)) {
            throw new ApiException(ErrorCode.BRIEFING_WEB_NOT_PUBLIC, "the address is not a public web address");
        }
        if (siteOwners.owner(user, address).isPresent()) {
            throw new ApiException(ErrorCode.BRIEFING_WEB_OWNED_SITE, "a plugin handles this site");
        }
        // IP 처럼 등록 도메인을 정할 수 없는 주소는 범위 판정의 기준이 없어 받지 않는다
        return LoginSites.site(WebHosts.host(address))
            .orElseThrow(() -> new ApiException(ErrorCode.BRIEFING_WEB_NOT_PUBLIC, "the address has no registered domain"));
    }


    private static String readText(String read) {
        String text = read == null ? "" : read.strip();
        if (text.isEmpty()) {
            throw new ApiException(ErrorCode.BRIEFING_WEB_READ_REQUIRED, "what to read is required");
        }
        if (text.length() > READ_MAX) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "what to read is longer than " + READ_MAX + " characters");
        }
        return text;
    }


    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}

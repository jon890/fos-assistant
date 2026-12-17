package com.bifos.assistant.browser.loginguide.application;

import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList.Ability;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList.Guide;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList.Item;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList.SafetyLine;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import com.bifos.assistant.browser.login.domain.type.SavedLoginSafety;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import com.bifos.assistant.browser.loginguide.application.port.PurchaseHandoffMode;
import com.bifos.assistant.browser.loginguide.application.port.SiteGuides;
import com.bifos.assistant.browser.loginguide.domain.SiteGuide;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 합친 「저장한 로그인」 목록의 줄마다 펼쳤을 때 보일 설명을 붙인다(docs/features/connectors/connection-guide/design.md). 작업 지식은 목록 전체에서 한
 * 번 읽고, 읽지 못하면 경고 로그를 남기고 모든 로그인 줄을 공통 글로 채운다. 목록, 스위치, 끊기의 응답은 그대로 200 이다.
 *
 * <p>사이트별 분기 없이 줄의 종류, 저장값 유무, 같은 사용자의 다른 줄, 공용 작업 지식만 본다. 글과 조건의 근거는 설계의 「공통 글」, 「공통 줄」 표가 갖는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SavedLoginGuides {

    static final String LOGIN_COMMON = "내 브라우저로 이 사이트에서 찾고 읽는 일을 도와요";
    static final String IDENTITY_READY = "대화에서 부탁하면 이 사이트의 간편인증 화면에 저장한 본인 정보를 넣고 인증 요청까지 해요";
    static final String IDENTITY_OFF = "저장한 본인 정보를 쓰는 일이 꺼져 있어요. 켜면 대화에서 부탁할 때 이 사이트의 간편인증 화면에 넣고 인증 요청까지 해요";
    static final String IDENTITY_NOT_READY = "지금은 저장한 본인 정보를 넣지 않아요";
    private static final List<SavedLoginSafety> IDENTITY_SAFETY = List.of(
        SavedLoginSafety.IDENTITY_SEALED, SavedLoginSafety.IDENTITY_THIS_SITE, SavedLoginSafety.AUTH_APP_BY_PERSON);

    private final SiteGuides siteGuides;
    private final PurchaseHandoffMode purchaseMode;
    private final BrowserSavedLoginRepository repository;


    /** 합친 목록의 줄마다 설명을 붙인다. 저장값 유무는 목록의 아이디가 아니라 그 사용자의 저장 줄로 본다. 아이디는 기록을 남기지 못하면 빈 글이기 때문이다. */
    public SavedLoginList attach(Long userId, SavedLoginList list) {
        Set<String> loginSites = list.items().stream().filter(item -> item.kind() == SavedLoginKind.LOGIN)
            .map(SavedLoginList.Item::site).collect(Collectors.toSet());
        List<BrowserSavedLogin> rows = loginSites.isEmpty() ? List.of() : repository.findByUserIdOrderBySiteAsc(userId);
        Set<String> withValues = rows.stream()
            .filter(BrowserSavedLogin::hasValues).map(BrowserSavedLogin::site).collect(Collectors.toSet());
        Set<String> confirmedSites = rows.stream().filter(row -> row.kind() == SavedLoginKind.LOGIN)
            .filter(row -> LoginMethod.parse(row.loginMethod()).filter(LoginMethod::userSelected).isPresent())
            .map(BrowserSavedLogin::site).collect(Collectors.toSet());
        return attach(list, withValues, confirmedSites, guides(loginSites), purchaseMode.lastChoice());
    }


    private Map<String, List<SiteGuide>> guides(Set<String> sites) {
        if (sites.isEmpty()) {
            return Map.of();
        }
        try {
            return siteGuides.forSites(sites);
        } catch (RuntimeException ex) {
            log.warn("연결 설명의 작업 지식을 읽지 못해 공통 글로 채운다 reason={}", ex.getClass().getSimpleName());
            return Map.of();
        }
    }


    /**
     * 목록의 {@code items} 줄마다 설명을 붙인다. 지운 줄에는 붙이지 않는다.
     *
     * @param withValues 아이디와 비밀번호가 저장된 로그인 줄의 사이트
     * @param confirmedSites 사용자가 제공자를 골랐다고 확인된 로그인 줄의 사이트
     * @param guides 로그인 줄의 사이트마다 공용 작업 지식 안내. 읽지 못했으면 빈 표를 준다
     * @param lastChoice 구매의 신규 접수가 마지막 선택으로 바뀌었는가
     */
    static SavedLoginList attach(SavedLoginList list, Set<String> withValues, Set<String> confirmedSites, Map<String, List<SiteGuide>> guides,
        boolean lastChoice) {
        List<Item> items = list.items().stream().map(item -> item.withGuide(item.kind() == SavedLoginKind.SIMPLE_AUTH
            ? identity(item, lastChoice)
            : login(item, list.items(), withValues.contains(item.site()), confirmedSites, guides.getOrDefault(item.site(), List.of()), lastChoice)))
            .toList();
        return new SavedLoginList(list.available(), items, list.deleted());
    }


    private static Guide identity(Item item, boolean lastChoice) {
        String text = !item.enabled() ? IDENTITY_OFF : item.status() == SavedLoginStatus.READY ? IDENTITY_READY : IDENTITY_NOT_READY;
        return new Guide(List.of(new Ability(null, text)), List.of(), lines(IDENTITY_SAFETY, lastChoice));
    }


    private static Guide login(Item item, List<Item> all, boolean hasValues, Set<String> confirmedSites, List<SiteGuide> guides, boolean lastChoice) {
        boolean provider = providerAccount(item, all, hasValues, confirmedSites);
        List<Ability> abilities = new ArrayList<>(guides.stream().filter(guide -> guide.summary() != null)
            .map(guide -> new Ability(guide.name(), guide.summary())).toList());
        if (abilities.isEmpty() && !provider) {
            abilities.add(new Ability(null, LOGIN_COMMON));
        }
        if (provider) {
            abilities.add(new Ability(null, accountText(item.siteName())));
        }
        List<String> notices = guides.stream().map(SiteGuide::notice).filter(Objects::nonNull).distinct().toList();
        List<SavedLoginSafety> safety = new ArrayList<>();
        if (hasValues) {
            safety.add(SavedLoginSafety.CREDENTIALS_SEALED);
        }
        safety.add(SavedLoginSafety.PAYMENT);
        safety.add(SavedLoginSafety.COOKIES_IN_PROFILE);
        if (provider) {
            safety.add(SavedLoginSafety.PROVIDER_PERSON_STEPS);
        }
        return new Guide(abilities, notices, lines(safety, lastChoice));
    }


    /**
     * 간편 로그인 계정 역할인가. 스위치가 켜진 다른 로그인 줄에서 사용자가 이 사이트를 제공자로 골랐고, 이 줄이 다시 로그인에 쓰일 수 있을 때다. 쓰일 수 있다는
     * 것은 저장값을 꺼내는 {@code SavedLogins.open} 의 조건과 같다.
     */
    static boolean providerAccount(Item item, List<Item> all, boolean hasValues, Set<String> confirmedSites) {
        if (!hasValues || !item.enabled() || !item.status().usable()) {
            return false;
        }
        return all.stream().filter(other -> other.kind() == SavedLoginKind.LOGIN && other.enabled() && confirmedSites.contains(other.site())
            && !other.site().equals(item.site()))
            .map(Item::method).filter(Objects::nonNull)
            .anyMatch(method -> method.kind() == LoginMethod.Kind.PROVIDER && method.providerSite() != null
                && LoginSites.key(method.providerSite()).equals(item.site()));
    }


    /** 「다른 사이트에 {이름}(으)로 로그인할 때도 이 계정을 써요」 다. */
    static String accountText(String siteName) {
        return "다른 사이트에 " + siteName + particle(siteName) + " 로그인할 때도 이 계정을 써요";
    }


    /** 끝 글자에 받침이 있고 그 받침이 ㄹ이 아니면 「으로」, 그 밖에는 「로」 다. 끝 글자가 한글 음절이 아니면 「로」 다. */
    static String particle(String name) {
        if (name == null || name.isEmpty()) {
            return "로";
        }
        char last = name.charAt(name.length() - 1);
        if (last < '가' || last > '힣') {
            return "로";
        }
        int coda = (last - '가') % 28;
        return coda == 0 || coda == 8 ? "로" : "으로";
    }


    private static List<SafetyLine> lines(List<SavedLoginSafety> ids, boolean lastChoice) {
        return ids.stream().map(id -> new SafetyLine(id, id.text(lastChoice))).toList();
    }
}

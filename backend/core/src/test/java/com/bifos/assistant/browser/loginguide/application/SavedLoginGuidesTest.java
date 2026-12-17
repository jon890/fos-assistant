package com.bifos.assistant.browser.loginguide.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList.Ability;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList.Guide;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList.Item;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList.SafetyLine;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import com.bifos.assistant.browser.login.domain.type.SavedLoginSafety;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.loginguide.domain.SiteGuide;
import com.bifos.assistant.shared.contract.ContractFiles;
import java.util.Arrays;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 저장한 로그인 줄마다 고르는 설명을 설계 docs/features/connectors/connection-guide/design.md 의 「공통 글」, 「공통 줄」 표와 대조한다. 줄과 작업 지식은
 * 모두 합성 값이다.
 */
class SavedLoginGuidesTest {

    private static final Instant NOW = Instant.parse("2026-12-15T00:00:00Z");
    private static final List<SavedLoginSafety> LOGIN_LINES = List.of(
        SavedLoginSafety.CREDENTIALS_SEALED, SavedLoginSafety.PAYMENT, SavedLoginSafety.COOKIES_IN_PROFILE);


    @Test
    @DisplayName("작업 지식 둘이 붙은 등록 도메인의 로그인 줄은 작업 지식마다 이름과 요약, 약관 첫 줄, 로그인 안전 줄 세 개를 보인다")
    void loginWithSeveralPlaybooks() {
        Item row = login("example-portal.com", null);
        Map<String, List<SiteGuide>> guides = Map.of("example-portal.com", List.of(
            new SiteGuide("예시 쇼핑", "상품을 찾아 비교해요", "이 사이트는 약관으로 AI 접속을 막아요"),
            new SiteGuide("예시 블로그", "- 글을 읽고 요약해요", null)));

        Guide guide = only(list(row), Set.of("example-portal.com"), guides, false);

        assertThat(guide.abilities()).containsExactly(new Ability("예시 쇼핑", "상품을 찾아 비교해요"), new Ability("예시 블로그", "- 글을 읽고 요약해요"));
        assertThat(guide.notices()).containsExactly("이 사이트는 약관으로 AI 접속을 막아요");
        assertThat(ids(guide)).isEqualTo(LOGIN_LINES);
    }


    @Test
    @DisplayName("요약 절이 있는 작업 지식이 없거나 작업 지식을 읽지 못하면 로그인 줄은 공통 글 하나와 빈 알아 둘 점을 보인다")
    void loginWithoutSummary() {
        Item row = login("shop.example", null);

        Guide noSummary = only(list(row), Set.of("shop.example"), Map.of("shop.example", List.of(new SiteGuide("예시 상점", null, null))), false);
        Guide failed = only(list(row), Set.of("shop.example"), Map.of(), false);

        assertThat(noSummary.abilities()).containsExactly(new Ability(null, SavedLoginGuides.LOGIN_COMMON));
        assertThat(noSummary.notices()).isEmpty();
        assertThat(failed).isEqualTo(noSummary);
    }


    @Test
    @DisplayName("아이디와 비밀번호 없이 로그인 방식만 저장한 줄에는 암호화 보관 줄이 없다")
    void methodOnlyHasNoCredentialLine() {
        Item row = login("shop.example", LoginMethod.provider("예시계정으로 로그인", "예시계정", "account.example", List.of()));

        Guide guide = only(list(row), Set.of(), Map.of(), false);

        assertThat(ids(guide)).containsExactly(SavedLoginSafety.PAYMENT, SavedLoginSafety.COOKIES_IN_PROFILE);
    }


    @Test
    @DisplayName("다른 줄이 이 사이트를 간편 로그인 제공자로 쓰면 사이트 요약 뒤에 계정 글을 더하고 간편 로그인 중 사람 몫 줄을 마지막에 보인다")
    void providerAccountKeepsSummary() {
        Item provider = login("account.example", null, "예시계정");
        Item user = login("shop.example", LoginMethod.provider("예시계정으로 로그인", "예시계정", "account.example", List.of()).confirmedByUser());
        Map<String, List<SiteGuide>> guides = Map.of("account.example", List.of(new SiteGuide("예시계정 메일", "메일을 읽어요", null)));

        Guide guide = of(list(provider, user), Set.of("account.example"), guides, false).get(0);

        assertThat(guide.abilities()).containsExactly(new Ability("예시계정 메일", "메일을 읽어요"),
            new Ability(null, "다른 사이트에 예시계정으로 로그인할 때도 이 계정을 써요"));
        assertThat(ids(guide)).containsExactly(SavedLoginSafety.CREDENTIALS_SEALED, SavedLoginSafety.PAYMENT,
            SavedLoginSafety.COOKIES_IN_PROFILE, SavedLoginSafety.PROVIDER_PERSON_STEPS);
    }


    @Test
    @DisplayName("간편 로그인 계정 역할인 줄에 맞는 요약이 없으면 사이트 공통 글을 빼고 계정 글만 보인다")
    void providerAccountWithoutSummary() {
        Item provider = login("account.example", null, "예시계정");
        Item user = login("shop.example", LoginMethod.provider("예시계정으로 로그인", "예시계정", "account.example", List.of()).confirmedByUser());

        Guide guide = of(list(provider, user), Set.of("account.example"), Map.of(), false).get(0);

        assertThat(guide.abilities()).containsExactly(new Ability(null, "다른 사이트에 예시계정으로 로그인할 때도 이 계정을 써요"));
    }


    @Test
    @DisplayName("값 없이 방식만 저장한 제공자 줄, 스위치를 끈 제공자 줄, 다시 확인이 필요한 제공자 줄, 스위치를 끈 줄의 방식, 제공자를 모르는 옛 기록은 계정 역할을 만들지 않는다")
    void providerAccountNeedsUsableValues() {
        LoginMethod viaAccount = LoginMethod.provider("예시계정으로 로그인", "예시계정", "account.example", List.of());
        Item user = login("shop.example", viaAccount.confirmedByUser());
        Item methodOnly = login("account.example", LoginMethod.site());
        Item off = item("account.example", "예시계정", SavedLoginStatus.READY, false, null);
        Item recheck = item("account.example", "예시계정", SavedLoginStatus.RECHECK, true, null);
        Item provider = login("account.example", null, "예시계정");
        Item oldRecord = login("other.example", LoginMethod.provider("예시계정으로 로그인", "예시계정", List.of()));
        Item userOff = item("shop.example", "shop.example", SavedLoginStatus.READY, false, viaAccount.confirmedByUser());

        assertThat(ids(of(list(methodOnly, user), Set.of(), Map.of(), false).get(0))).doesNotContain(SavedLoginSafety.PROVIDER_PERSON_STEPS);
        assertThat(ids(of(list(off, user), Set.of("account.example"), Map.of(), false).get(0))).doesNotContain(SavedLoginSafety.PROVIDER_PERSON_STEPS);
        assertThat(ids(of(list(recheck, user), Set.of("account.example"), Map.of(), false).get(0)))
            .doesNotContain(SavedLoginSafety.PROVIDER_PERSON_STEPS);
        assertThat(ids(of(list(provider, userOff), Set.of("account.example"), Map.of(), false).get(0)))
            .doesNotContain(SavedLoginSafety.PROVIDER_PERSON_STEPS);
        assertThat(of(list(provider, oldRecord), Set.of("account.example"), Map.of(), false).get(0).abilities())
            .containsExactly(new Ability(null, SavedLoginGuides.LOGIN_COMMON));
        assertThat(ids(of(list(provider, login("other.example", viaAccount)), Set.of("account.example"), Map.of(), false).get(0)))
            .doesNotContain(SavedLoginSafety.PROVIDER_PERSON_STEPS);
    }


    @Test
    @DisplayName("간편인증 줄은 작업 지식 없이 스위치와 상태에 맞는 공통 글 하나와 본인 정보 안전 줄 세 개를 보인다")
    void simpleAuthByState() {
        Item ready = identity(SavedLoginStatus.READY, true);
        Item off = identity(SavedLoginStatus.READY, false);
        Item notReady = identity(SavedLoginStatus.UNVERIFIED, true);
        Map<String, List<SiteGuide>> guides = Map.of("cert.example", List.of(new SiteGuide("예시 인증", "무시할 요약", "무시할 약관")));

        assertThat(only(list(ready), Set.of(), guides, false).abilities()).containsExactly(new Ability(null, SavedLoginGuides.IDENTITY_READY));
        assertThat(only(list(off), Set.of(), guides, false).abilities()).containsExactly(new Ability(null, SavedLoginGuides.IDENTITY_OFF));
        assertThat(only(list(notReady), Set.of(), guides, false).abilities())
            .containsExactly(new Ability(null, SavedLoginGuides.IDENTITY_NOT_READY));
        Guide guide = only(list(ready), Set.of(), guides, false);
        assertThat(guide.notices()).isEmpty();
        assertThat(ids(guide)).containsExactly(SavedLoginSafety.IDENTITY_SEALED, SavedLoginSafety.IDENTITY_THIS_SITE,
            SavedLoginSafety.AUTH_APP_BY_PERSON);
    }


    @Test
    @DisplayName("결제 줄은 구매의 신규 접수 전환 전에는 주문서 넘기기 글, 전환 뒤에는 마지막 선택 글이다")
    void paymentLineFollowsIntake() {
        Item row = login("shop.example", null);

        String before = payment(only(list(row), Set.of("shop.example"), Map.of(), false));
        String after = payment(only(list(row), Set.of("shop.example"), Map.of(), true));

        assertThat(before).startsWith("구매는 비서가 주문서까지 준비하고").contains("비서가 누르지 않고");
        assertThat(after).startsWith("마지막 선택에서 구매를 맡긴 주문만");
    }


    @Test
    @DisplayName("계정 글의 조사는 받침이 없거나 ㄹ 받침이면 「로」, 그 밖의 받침이면 「으로」, 끝 글자가 한글이 아니면 「로」 다")
    void particleFollowsLastLetter() {
        assertThat(SavedLoginGuides.particle("가나")).isEqualTo("로");
        assertThat(SavedLoginGuides.particle("가을")).isEqualTo("로");
        assertThat(SavedLoginGuides.particle("가방")).isEqualTo("으로");
        assertThat(SavedLoginGuides.particle("account.example")).isEqualTo("로");
        assertThat(SavedLoginGuides.particle("Example")).isEqualTo("로");
    }


    @Test
    @DisplayName("지운 줄에는 설명을 붙이지 않고 그대로 둔다")
    void deletedUntouched() {
        SavedLoginList.Deleted deleted = new SavedLoginList.Deleted("gone.example", "gone.example", true, List.of(), false);
        SavedLoginList source = new SavedLoginList(true, List.of(login("shop.example", null)), List.of(deleted));

        SavedLoginList result = SavedLoginGuides.attach(source, Set.of("shop.example"), Set.of(), Map.of(), false);

        assertThat(result.deleted()).containsExactly(deleted);
        assertThat(result.items().get(0).guide()).isNotNull();
    }


    @Test
    @DisplayName("계약의 안전 줄 id 목록과 서버의 안전 줄 종류가 같은 값을 같은 차례로 갖는다")
    void safetyIdsMatchContract() {
        List<String> contract = ContractFiles.load().getComponents().getSchemas().get("SavedLoginSafetyId").getEnum().stream()
            .map(String::valueOf).toList();

        assertThat(contract).containsExactlyElementsOf(Arrays.stream(SavedLoginSafety.values()).map(Enum::name).toList());
    }


    private static List<SavedLoginSafety> ids(Guide guide) {
        return guide.safety().stream().map(SafetyLine::id).toList();
    }


    private static String payment(Guide guide) {
        return guide.safety().stream().filter(line -> line.id() == SavedLoginSafety.PAYMENT).findFirst().orElseThrow().text();
    }


    private static Guide only(SavedLoginList list, Set<String> withValues, Map<String, List<SiteGuide>> guides, boolean lastChoice) {
        List<Guide> guidesOf = of(list, withValues, guides, lastChoice);
        assertThat(guidesOf).hasSize(1);
        return guidesOf.get(0);
    }


    private static List<Guide> of(SavedLoginList list, Set<String> withValues, Map<String, List<SiteGuide>> guides, boolean lastChoice) {
        Set<String> confirmed = list.items().stream().filter(item -> item.method() != null && item.method().userSelected())
            .map(Item::site).collect(Collectors.toSet());
        return SavedLoginGuides.attach(list, withValues, confirmed, guides, lastChoice).items().stream().map(Item::guide).toList();
    }


    private static SavedLoginList list(Item... items) {
        return new SavedLoginList(true, List.of(items), List.of());
    }


    private static Item login(String site, LoginMethod method) {
        return login(site, method, LoginSites.name(site));
    }


    private static Item login(String site, LoginMethod method, String name) {
        return new Item(site, name, "", NOW, null, SavedLoginStatus.READY, true, List.of(), method);
    }


    private static Item item(String site, String name, SavedLoginStatus status, boolean enabled, LoginMethod method) {
        return new Item(site, name, "", NOW, null, status, enabled, List.of(), method);
    }


    private static Item identity(SavedLoginStatus status, boolean enabled) {
        return new Item("cert.example", "cert.example", SavedLoginKind.SIMPLE_AUTH, "", NOW, null, status, enabled, List.of(), null, null);
    }
}

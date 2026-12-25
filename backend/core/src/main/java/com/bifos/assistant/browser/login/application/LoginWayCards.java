package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginWays;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.JudgedWays;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 판단이 고른 로그인 방법으로 방법 고르기 카드와 앱에 옮길 코드, QR 카드를 만든다(docs/features/browser/in-chat-login/flow.md 의 「로그인 방법 고르기」). 무엇이
 * 방법이고 코드인지는 판단이 정하고, 여기서는 번호가 지금 화면의 요소인지와 보여도 되는 화면인지만 본다. 진행 기록의 잠금을 쥔 쪽이 부른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class LoginWayCards {

    /** "다른 방법" 과 "새 코드 받기" 의 번호다. 방법의 번호처럼 {@code method} 입구로 온다. */
    static final String BACK = Sha256.hex16("way\nback");
    static final String REFRESH = Sha256.hex16("way\nrefresh");
    /** 카드에 보일 코드의 글자 수 상한이다. 넘으면 코드가 아니라 문장이라 보이지 않는다. */
    private static final int MAX_CODE = 40;
    /** 코드가 바뀔 때마다 남은 시간을 다시 판단하는 횟수의 상한이다. 카드를 오래 열어 두어도 판단이 끝없이 늘지 않게 한다. */
    private static final int MAX_ROTATIONS = 5;
    private static final Set<JudgeStage> STAGES = Set.of(JudgeStage.CREDENTIALS, JudgeStage.APPROVAL, JudgeStage.HUMAN);


    /** 종류마다 하나인 방법의 번호다. 화면이 바뀌어도 같아, 카드를 다시 그리는 사이에 눌러도 그 방법을 찾는다. */
    static String id(WayKind kind) {
        return Sha256.hex16("way\n" + kind.wire());
    }


    /** 그 번호의 방법이다. 간편 로그인은 단추마다 번호가 달라 여기서 찾지 않는다. */
    static Optional<WayKind> kind(String id) {
        return Stream.of(WayKind.ID, WayKind.CODE, WayKind.QR).filter(kind -> id(kind).equals(id)).findFirst();
    }


    /** 그 방법의 칸이나 코드, 그림이 판단한 화면에 이미 나와 있는가. */
    static boolean visible(LoginJudgment judgment, WayKind kind) {
        return kind == WayKind.ID ? judgment.username() != null || judgment.password() != null : judgment.ways().shows(kind);
    }


    /** 카드에 보인 판단에 사람이 고를 방법이 둘 이상인가. */
    static boolean asks(LoginEntry entry) {
        return entry.shown != null && entry.shown.judgment() != null && entry.shown.judgment().login() && asks(usable(entry, entry.shown));
    }


    private static boolean asks(List<JudgedWays.Option> options) {
        return new JudgedWays(options, null, List.of(), null, null).asks();
    }


    /**
     * 방법을 고르거나 앱에 옮길 것이 있는 화면의 카드다. 값을 낸 뒤나 간편 로그인을 따라가는 중이거나, 방법이 하나뿐이고 앱 방법이 아니면 빈 값이고 지금의 단계
     * 카드를 쓴다. 아이디와 비밀번호를 고른 화면이면 빈 값이고 {@link LoginEntry.WayStage#fields} 가 참이다.
     */
    static Optional<LoginCardState> card(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState, LoginScreens elements,
        LoginCards cards, Instant now) {
        LoginEntry.WayStage stage = entry.ways;
        stage.fields = false;
        LoginJudgment judgment = result.judgment();
        if (!judgment.login() || !STAGES.contains(judgment.stage()) || entry.provider != null || entry.progress.submitted().isPresent()) {
            return Optional.empty();
        }
        List<JudgedWays.Option> options = usable(entry, result);
        boolean asks = asks(options);
        boolean single = !asks && options.size() == 1 && options.getFirst().kind().onPhone();
        if (!asks && !single) {
            return Optional.empty();
        }
        stage.seen |= asks;
        LoginMethod remembered = stage.asked ? null : cards.rememberedWay(entry.userId, formState.site()).orElse(null);
        WayKind kind = single ? options.getFirst().kind() : picked(stage, judgment, options, remembered);
        if (kind == WayKind.PROVIDER) {
            // 기억한 간편 로그인이다. 웹이 한 번 고르는 지금의 기억한 방식 카드로 간다
            return Optional.empty();
        }
        if (kind != null && visible(judgment, kind)) {
            if (kind == WayKind.ID) {
                stage.fields = true;
                stage.onPhone = null;
                return Optional.empty();
            }
            Optional<LoginCardState> shown = onPhone(entry, tab, result, formState, elements, kind, now);
            if (shown.isPresent()) {
                stage.retried = false;
                return shown;
            }
        }
        if (kind != null && (stage.chosen == kind || visible(judgment, kind))) {
            // 고른 방법이 화면에 없거나 코드와 그림을 꺼내지 못했다. 한 번만 다시 판단하고, 그래도 없으면 목록에 안내를 단다
            if (!stage.retried) {
                stage.retried = true;
                entry.judges.forget(LoginJudging.printOf(entry, result.digest()));
                return Optional.of(LoginJudging.judgingState(formState));
            }
            entry.unpressed = name(entry, result, options.stream().filter(option -> option.kind() == kind).findFirst().orElse(null), kind);
            stage.back();
        }
        return Optional.of(method(entry, result, formState, options, remembered));
    }


    /** 사람이 고른 방법이 먼저이고, 없으면 기억한 방법이다. 기억한 방법이 지금 화면에 나와 있지 않으면 고르지 않고 목록의 맨 앞에 둔다. */
    private static WayKind picked(LoginEntry.WayStage stage, LoginJudgment judgment, List<JudgedWays.Option> options, LoginMethod remembered) {
        if (stage.chosen != null || remembered == null) {
            return stage.chosen;
        }
        WayKind kind = remembered.wayKind();
        boolean ready = options.stream().anyMatch(option -> matches(option, remembered)) && (kind == WayKind.PROVIDER || visible(judgment, kind));
        return ready ? kind : null;
    }


    private static boolean matches(JudgedWays.Option option, LoginMethod remembered) {
        return option.kind() == remembered.wayKind() && (option.kind() != WayKind.PROVIDER || Objects.equals(option.site(), remembered.providerSite()));
    }


    /** 카드에 올릴 수 있는 방법이다. 지금 누를 수 없는 것과, 보여서는 안 되는 화면의 코드와 QR 을 뺀다. */
    private static List<JudgedWays.Option> usable(LoginEntry entry, JudgeSlot.Result result) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest digest = result.digest();
        boolean showable = showable(judgment, digest);
        return judgment.ways().options().stream().filter(option -> showable || !option.kind().onPhone())
            .filter(option -> option.kind() == WayKind.PROVIDER ? provider(entry, result, option).isPresent()
                : visible(judgment, option.kind()) || opener(option, digest).isPresent())
            .toList();
    }


    /** 코드와 QR 을 카드에 보여도 되는 화면인가. 암호화한 연결이 아니거나 결제, 탈퇴 단추가 있는 화면이면 거짓이다. */
    static boolean showable(LoginJudgment judgment, LoginScreenDigest digest) {
        return digest.https()
            && judgment.buttons().stream().noneMatch(button -> button.use() == ButtonUse.PAYMENT || button.use() == ButtonUse.WITHDRAW);
    }


    /** 그 방법을 여는 탭이나 단추다. 다른 호스트로 가는 링크나 지금 눌리지 않는 요소면 빈 값이다. */
    static Optional<LoginScreenDigest.Element> opener(JudgedWays.Option option, LoginScreenDigest digest) {
        return digest.element(option.press()).filter(element -> openable(element, digest));
    }


    /** 새 코드를 받는 단추다. 없거나 누를 수 없으면 빈 값이다. */
    static Optional<LoginScreenDigest.Element> refresher(LoginJudgment judgment, LoginScreenDigest digest) {
        return digest.element(judgment.ways().refresh()).filter(element -> openable(element, digest));
    }


    private static boolean openable(LoginScreenDigest.Element element, LoginScreenDigest digest) {
        boolean link = element.link() && !element.href().isEmpty() && !element.href().equals(digest.hostOf(element));
        return !element.disabled() && !Boolean.FALSE.equals(element.pressable()) && digest.docOf(element).isPresent() && !link;
    }


    /** 그 방법의 간편 로그인 선택지다. 번호가 지금 카드의 선택지와 같아 고르기는 간편 로그인의 길이 맡는다. */
    private static Optional<LoginCardState.Choice> provider(LoginEntry entry, JudgeSlot.Result result, JudgedWays.Option option) {
        return result.digest().element(option.press())
            .map(element -> entry.elementId("provider", entry.shownTab, result.digest().timeOrigin(), element.n(), element.label()))
            .flatMap(id -> LoginJudging.providers(entry, result).stream().filter(choice -> choice.id().equals(id)).findFirst());
    }


    private static LoginCardState method(LoginEntry entry, JudgeSlot.Result result, LoginCardState formState, List<JudgedWays.Option> options,
        LoginMethod remembered) {
        List<JudgedWays.Option> ordered = new ArrayList<>(options);
        if (remembered != null) {
            // 기억한 방법을 맨 앞에 둔다. 나머지는 판단이 정한 쉬운 차례 그대로다
            options.stream().filter(option -> matches(option, remembered)).findFirst().ifPresent(option -> {
                ordered.remove(option);
                ordered.addFirst(option);
            });
        }
        List<LoginWays.Option> shown = ordered.stream()
            .map(option -> option.kind() == WayKind.PROVIDER
                ? provider(entry, result, option).map(choice -> new LoginWays.Option(choice.id(), WayKind.PROVIDER, choice.label(), choice.site()))
                    .orElseThrow()
                : new LoginWays.Option(id(option.kind()), option.kind(), name(entry, result, option), null))
            .toList();
        String why = ordered.getFirst().equals(result.judgment().ways().options().getFirst())
            ? LoginScreenDigest.siteMessage(result.judgment().ways().why(), LoginJudging.held(entry)).orElse(null) : null;
        return LoginJudging.step(entry, formState, LoginStep.METHOD, List.of(), null, null).withWays(new LoginWays(shown, why, null));
    }


    /** 화면의 글에서 온 방법 이름이다. 글이 없거나 쥔 값이 든 글이거나 이름으로 쓰기에 길면 null 이다. */
    private static String name(LoginEntry entry, JudgeSlot.Result result, JudgedWays.Option option) {
        Optional<String> text = result.masked().text(option.text()).map(LoginScreenDigest.Text::text)
            .or(() -> result.masked().element(option.press()).map(LoginScreenDigest.Element::label));
        return text.filter(found -> !found.isBlank() && found.length() <= LoginMethod.MAX_TEXT)
            .flatMap(found -> LoginScreenDigest.shownText(found, LoginJudging.held(entry), LoginMethod.MAX_TEXT)).orElse(null);
    }


    /** 누르지 못했다는 안내에 쓸 이름이다. 화면에 이름이 없으면 종류의 이름이다. */
    static String name(LoginEntry entry, JudgeSlot.Result result, JudgedWays.Option option, WayKind kind) {
        String shown = result == null || option == null ? null : name(entry, result, option);
        if (shown != null) {
            return shown;
        }
        return switch (kind) {
            case ID -> "아이디로 로그인";
            case CODE -> "앱에 코드 넣기";
            case QR -> "QR 찍기";
            case PROVIDER -> "간편 로그인";
        };
    }


    /**
     * 앱에 옮길 코드나 QR 의 카드다. 단계와 끝을 알아채는 길은 휴대폰 승인 기다리기와 같다. QR 을 골랐어도 코드가 함께 있으면 둘 다 준다. 시간이 지난 화면이면
     * 코드와 그림 없이 시간 지남만 알린다. 꺼내지 못했으면 빈 값이다.
     */
    private static Optional<LoginCardState> onPhone(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState,
        LoginScreens elements, WayKind kind, Instant now) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest digest = result.digest();
        Optional<String> code = code(entry, result);
        boolean rotated = rotated(entry, result, code);
        boolean expired = judgment.expired() && !rotated;
        Optional<String> qr = kind == WayKind.QR && !expired
            ? digest.element(judgment.ways().qr()).flatMap(element -> elements.capture(entry.browserKey, tab, digest.timeOrigin(), element))
            : Optional.empty();
        if (!expired && code.isEmpty() && qr.isEmpty()) {
            return Optional.empty();
        }
        entry.ways.onPhone = kind;
        entry.ways.host = digest.host();
        LoginApproval approval = new LoginApproval(entry.guide(result), rotated ? null : entry.remaining(result, now), expired, List.of(),
            expired ? null : code.orElse(null), qr.orElse(null), REFRESH);
        String title = result.masked().text(judgment.title()).map(LoginScreenDigest.Text::text)
            .flatMap(text -> LoginScreenDigest.siteMessage(text, LoginJudging.held(entry))).orElse(null);
        return Optional.of(LoginJudging.step(entry, formState, LoginStep.HUMAN, List.of(), null, approval)
            .withSite(LoginJudging.siteMessage(entry, result, judgment.message()), entry.savedMark()).withHumanTitle(title));
    }


    /**
     * 판단한 뒤 화면의 코드가 바뀌었는가. 바뀐 코드는 바로 보이고, 남은 시간은 옛 코드의 것이라 코드마다 한 번 다시 판단하게 한다. 화면의 시간 글을 서버가 읽지
     * 않으려는 것이다.
     */
    private static boolean rotated(LoginEntry entry, JudgeSlot.Result result, Optional<String> code) {
        LoginEntry.WayStage stage = entry.ways;
        if (code.isEmpty() || code.equals(code(result.judgment(), result.digest()))) {
            return false;
        }
        if (!code.get().equals(stage.rotated) && stage.rotations < MAX_ROTATIONS) {
            stage.rotated = code.get();
            stage.rotations++;
            entry.judges.again(LoginJudging.printOf(entry, result.digest()));
        }
        return true;
    }


    /**
     * 앱에 넣을 코드다. 카드를 읽을 때의 지금 화면에서 판단이 고른 번호의 글을 꺼낸다. 문서가 바뀌었거나 그 번호가 같은 자리의 글인지 알 수 없으면 옛 코드를
     * 보이지 않고 빈 값이다. 보여서는 안 되는 화면이어도 빈 값이다.
     */
    static Optional<String> code(LoginEntry entry, JudgeSlot.Result result) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest judged = result.digest();
        if (!showable(judgment, judged)) {
            return Optional.empty();
        }
        LoginScreenDigest live = entry.ways.live;
        if (live == null) {
            return code(judgment, judged);
        }
        boolean same = live.url().equals(judged.url()) && live.timeOrigin() == judged.timeOrigin() && samePlace(judgment.ways().code(), judged, live);
        return same ? code(judgment, live) : Optional.empty();
    }


    private static Optional<String> code(LoginJudgment judgment, LoginScreenDigest digest) {
        List<String> parts = judgment.ways().code().stream().map(digest::text).flatMap(Optional::stream).map(text -> text.text().strip()).toList();
        boolean spelled = parts.size() > 1 && parts.stream().allMatch(part -> part.length() == 1);
        String joined = String.join(spelled ? "" : " ", parts).strip();
        return joined.isEmpty() || joined.length() > MAX_CODE || parts.size() != judgment.ways().code().size() ? Optional.empty() : Optional.of(joined);
    }


    /** 코드 번호가 두 요약에서 같은 자리인가. 숫자만 바뀌었거나, 코드 말고 다른 글이 숫자를 빼면 모두 그대로일 때다. */
    private static boolean samePlace(List<Integer> code, LoginScreenDigest judged, LoginScreenDigest live) {
        boolean digitsOnly = code.stream().allMatch(n -> shape(judged, n).isPresent() && shape(judged, n).equals(shape(live, n)));
        return digitsOnly || others(code, judged).equals(others(code, live));
    }


    private static Optional<String> shape(LoginScreenDigest digest, Integer n) {
        return digest.text(n).map(LoginWayCards::shape);
    }


    private static String shape(LoginScreenDigest.Text text) {
        return text.text().replaceAll("\\d", "");
    }


    private static String others(List<Integer> code, LoginScreenDigest digest) {
        return digest.texts().stream().map(text -> text.n() + "\n" + (code.contains(text.n()) ? "" : shape(text))).collect(Collectors.joining("\n"));
    }


    /** 방법이 둘 이상인 화면을 지난 흐름이면 "다른 방법" 을 더한 카드다. 목록을 보이는 중이거나 끝났거나 판단 중이면 그대로다. */
    static LoginCardState withBack(LoginEntry entry, LoginCardState card) {
        boolean none = card.step() == LoginStep.METHOD || card.step() == LoginStep.JUDGING || card.step() == LoginStep.WORKING
            || card.step() == LoginStep.DONE;
        return none || !entry.ways.seen || entry.finished ? card : card.withWays(new LoginWays(List.of(), null, BACK));
    }
}

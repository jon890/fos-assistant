package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사이트의 로그인 방식이다({@code browser_saved_login.login_method}, docs/features/browser/in-chat-login/design.md 의 「PR7 로그인 방식 저장」).
 *
 * <p>{@code PROVIDER} 는 간편 로그인이고 {@code label} 은 고른 단추의 글, {@code name} 은 그 글에서 뗀 이름, {@code providerSite}(JSON 의 {@code site})는 판단이 그 단추에
 * 정한 제공자의 등록 도메인이다. 다시 로그인은 {@code site} 가 같은 단추를 찾고, {@code site} 가 없는 옛 기록은 같은 글의 단추를 찾는다(설계
 * DECISION41). {@code options} 는 고를 때 화면에 있던 간편 로그인 단추들이고 목록에서 방식을 바꿀 때 고를 거리다. {@code SITE}, {@code CODE}, {@code QR} 는
 * 사이트 자체 아이디, 앱에 넣는 코드, 앱으로 찍는 QR 이고 다른 칸이 비어 있다. 단추 글은 로그인 화면의 단추 이름이라 계정 정보를 담지 않는다. 그래도 카드 응답과 목록에만 나가고 기록과 로그에는 넣지 않는다.
 *
 * <p>{@code account} 는 그 제공자의 계정 고르기에서 고른 계정 항목 안 글 덩어리(앞 3개)마다의 HMAC 이다. 주인의 데이터 key 에서 이 쓰임만의 key 를 뽑아
 * 만들고 원문은 두지 않는다. 다음 계정 고르기에서 이 값을 모두 품은 항목이 하나뿐이면 서버가 고른다(설계 「PR9 동의와 계정 고르기」, DECISION47). 목록
 * 응답에는 내보내지 않는다({@link #forList}). {@code replacesAccount} 는 칸에 넣지 않는 기록 때의 표시다. 참이면 이번 로그인이 아이디와 비밀번호로
 * 계정을 새로 정해 같은 제공자의 지난 기억을 남기지 않는다({@link #keepingAccountOf}). {@code picked} 는 사용자가 이 사이트에서 제공자를 고른
 * 기록이다. 옛 기록에서 이 값이 빠져 있으면 자동으로 쓰지 않는다.
 */
public record LoginMethod(
    Kind kind, String label, String name, @JsonProperty("site") String providerSite, List<Option> options,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> account, @JsonIgnore boolean replacesAccount,
    @JsonProperty("picked") @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean userSelected) {


    /** 단추 글과 이름의 글자 상한이다. 화면 읽기 식의 상한과 같다. */
    public static final int MAX_TEXT = 40;
    /** 고를 거리의 상한이다. 화면 읽기 식이 돌려주는 단추 수와 같다. */
    public static final int MAX_OPTIONS = 5;
    /** 칸({@code browser_saved_login.login_method})의 글자 상한이다. 넘으면 기억한 계정과 뒤쪽 선택지를 뺀다. */
    static final int MAX_JSON = 1000;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public enum Kind {
        /** 다른 계정 사이트의 단추로 들어가는 간편 로그인이다. */
        PROVIDER,
        /** 사이트 자체 아이디다. */
        SITE,
        /** 화면의 코드를 휴대폰 앱에 넣는다. 코드는 담지 않는다. */
        CODE,
        /** 화면의 QR 을 휴대폰 앱으로 찍는다. 그림은 담지 않는다. */
        QR
    }

    /** 간편 로그인 단추 하나다. {@code site} 는 제공자의 등록 도메인이고 옛 기록이면 null 이다. */
    public record Option(String name, String label, String site) {

        /** 제공자를 모르는 단추다. */
        public Option(String name, String label) {
            this(name, label, null);
        }


        /** 같은 제공자의 단추인가. 둘 다 {@code site} 가 있으면 그것으로, 아니면 글로 본다. */
        public boolean sameProvider(String otherSite, String otherLabel) {
            return site != null && otherSite != null ? site.equals(otherSite) : Objects.equals(label, otherLabel);
        }
    }


    public LoginMethod {
        Objects.requireNonNull(kind, "kind");
        options = options == null ? List.of() : List.copyOf(options);
        account = account == null ? List.of() : List.copyOf(account);
    }


    /** 기억한 계정이 없는 방식이다. */
    public LoginMethod(Kind kind, String label, String name, String providerSite, List<Option> options) {
        this(kind, label, name, providerSite, options, List.of());
    }


    /** 칸의 JSON 에서 읽는다. {@code picked} 가 없는 옛 기록은 사용자가 골랐는지 확인할 수 없다. */
    @JsonCreator
    static LoginMethod read(@JsonProperty("kind") Kind kind, @JsonProperty("label") String label, @JsonProperty("name") String name,
        @JsonProperty("site") String providerSite, @JsonProperty("options") List<Option> options, @JsonProperty("account") List<String> account,
        @JsonProperty("picked") Boolean userSelected) {
        return new LoginMethod(kind, label, name, providerSite, options, account, false, Boolean.TRUE.equals(userSelected));
    }


    /** 기록 때의 표시가 없는 방식이다. */
    public LoginMethod(Kind kind, String label, String name, String providerSite, List<Option> options, List<String> account) {
        this(kind, label, name, providerSite, options, account, false, false);
    }


    /** 제공자를 모르는 고른 간편 로그인이다. */
    public static LoginMethod provider(String label, String name, List<Option> options) {
        return provider(label, name, null, options);
    }


    /** 고른 간편 로그인이다. 고른 단추를 고를 거리의 맨 앞에 두고, 같은 글은 한 번만, 상한까지만 둔다. */
    public static LoginMethod provider(String label, String name, String site, List<Option> options) {
        List<Option> kept = new ArrayList<>();
        kept.add(new Option(name, label, site));
        for (Option option : options) {
            if (kept.size() < MAX_OPTIONS && kept.stream().noneMatch(seen -> seen.label().equals(option.label()))) {
                kept.add(option);
            }
        }
        return new LoginMethod(Kind.PROVIDER, label, name, site, kept);
    }


    public static LoginMethod site() {
        return new LoginMethod(Kind.SITE, null, null, null, List.of());
    }


    /** 사용자가 고른 방법이다. 간편 로그인은 단추 글이 필요해 {@link #provider} 가 만든다. */
    public static LoginMethod way(WayKind chosen) {
        Kind kind = switch (chosen) {
            case ID -> Kind.SITE;
            case CODE -> Kind.CODE;
            case QR -> Kind.QR;
            case PROVIDER -> throw new IllegalArgumentException("provider");
        };
        return new LoginMethod(kind, null, null, null, List.of()).confirmedByUser();
    }


    /** 이 방식에 맞는 방법의 종류다. */
    public WayKind wayKind() {
        return switch (kind) {
            case SITE -> WayKind.ID;
            case CODE -> WayKind.CODE;
            case QR -> WayKind.QR;
            case PROVIDER -> WayKind.PROVIDER;
        };
    }


    /** 고를 거리 가운데 그 글의 단추로 바꾼 방식이다. 같은 제공자면 기억한 계정을 남기고, 다른 제공자면 버린다. 고를 거리에 없으면 빈 값이다. */
    public Optional<LoginMethod> choose(String chosen) {
        return options.stream().filter(option -> option.label().equals(chosen)).findFirst()
            .map(option -> new LoginMethod(Kind.PROVIDER, option.label(), option.name(), option.site(), options,
                kind == Kind.PROVIDER && sameProvider(option.site(), option.label()) ? account : List.of(), false, true));
    }


    /** 기억한 계정을 바꾼 방식이다. */
    public LoginMethod withAccount(List<String> remembered) {
        return new LoginMethod(kind, label, name, providerSite, options, remembered, replacesAccount, userSelected);
    }


    /**
     * 계정 고르기 없이 아이디와 비밀번호를 넣어 로그인한 방식이다. 넣은 계정이 지난 기억과 다를 수 있어 같은 제공자의 지난 기억을 남기지 않는다. 고른 계정이
     * 있으면 그것이 새 기억이라 이 표시와 상관없다.
     */
    public LoginMethod replacingAccount() {
        return new LoginMethod(kind, label, name, providerSite, options, account, true, userSelected);
    }


    /** 사용자가 고른 것으로 확인한 방식이다. */
    public LoginMethod confirmedByUser() {
        return new LoginMethod(kind, label, name, providerSite, options, account, replacesAccount, true);
    }


    /** 기억한 계정과 선택 확인 표시를 빼고 목록에 보일 방식이다. */
    public LoginMethod forList() {
        return new LoginMethod(kind, label, name, providerSite, options, List.of(), false, false);
    }


    /**
     * 새로 기록할 방식에 기억한 계정이 없고 지난 방식이 같은 제공자의 간편 로그인이면 지난 계정을 남긴 방식이다. 제공자 세션으로 바로 돌아와 계정 고르기가
     * 없었던 로그인은 전에 고른 계정을 잊지 않는다. 아이디와 비밀번호를 넣어 로그인했거나({@link #replacingAccount}) 제공자가 바뀌면 지난 계정을 버린다.
     */
    public LoginMethod keepingAccountOf(Optional<LoginMethod> before) {
        if (!account.isEmpty() || replacesAccount || kind != Kind.PROVIDER) {
            return this;
        }
        return before.filter(old -> old.kind() == Kind.PROVIDER && old.sameProvider(providerSite, label)).map(old -> withAccount(old.account()))
            .orElse(this);
    }


    /** 같은 제공자의 단추인가. 둘 다 {@code site} 가 있으면 그것으로, 아니면 글로 본다. */
    public boolean sameProvider(String otherSite, String otherLabel) {
        return new Option(name, label, providerSite).sameProvider(otherSite, otherLabel);
    }


    /** 칸의 JSON 을 읽는다. 비었거나 읽지 못하거나 모양이 어긋나면 빈 값이다. */
    public static Optional<LoginMethod> parse(String json) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            LoginMethod read = JSON.readValue(json, LoginMethod.class);
            boolean named = read.label() != null && !read.label().isBlank() && read.name() != null && !read.name().isBlank();
            return read.kind() != Kind.PROVIDER || named ? Optional.of(read) : Optional.empty();
        } catch (JacksonException | NullPointerException e) {
            return Optional.empty();
        }
    }


    /** 칸에 넣을 JSON 이다. 칸의 글자 상한을 넘으면 기억한 계정부터 빼고 뒤쪽 선택지를 덜어 낸다. */
    public String toJson() {
        String json = JSON.writeValueAsString(this);
        if (json.length() <= MAX_JSON) {
            return json;
        }
        if (!account.isEmpty()) {
            return withAccount(List.of()).toJson();
        }
        return options.isEmpty() ? json
            : new LoginMethod(kind, label, name, providerSite, options.subList(0, options.size() - 1), account, replacesAccount, userSelected).toJson();
    }
}

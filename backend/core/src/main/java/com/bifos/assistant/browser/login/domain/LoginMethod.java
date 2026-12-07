package com.bifos.assistant.browser.login.domain;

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
 * DECISION41). {@code options} 는 고를 때 화면에 있던 간편 로그인 단추들이고 목록에서 방식을 바꿀 때 고를 거리다. {@code SITE} 는 사이트 자체 아이디이고
 * 다른 칸이 비어 있다. 단추 글은 로그인 화면의 단추 이름이라 계정 정보를 담지 않는다. 그래도 카드 응답과 목록에만 나가고 기록과 로그에는 넣지 않는다.
 */
public record LoginMethod(Kind kind, String label, String name, @JsonProperty("site") String providerSite, List<Option> options) {


    /** 단추 글과 이름의 글자 상한이다. 화면 읽기 식의 상한과 같다. */
    public static final int MAX_TEXT = 40;
    /** 고를 거리의 상한이다. 화면 읽기 식이 돌려주는 단추 수와 같다. */
    public static final int MAX_OPTIONS = 5;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public enum Kind {
        /** 다른 계정 사이트의 단추로 들어가는 간편 로그인이다. */
        PROVIDER,
        /** 사이트 자체 아이디다. */
        SITE
    }

    /** 간편 로그인 단추 하나다. {@code site} 는 제공자의 등록 도메인이고 옛 기록이면 null 이다. */
    public record Option(String name, String label, String site) {

        /** 제공자를 모르는 단추다. */
        public Option(String name, String label) {
            this(name, label, null);
        }


        /** 같은 제공자의 단추인가. 둘 다 {@code site} 가 있으면 그것으로, 아니면 글로 본다. */
        public boolean sameProvider(String otherSite, String otherLabel) {
            return site != null && otherSite != null ? site.equals(otherSite) : label.equals(otherLabel);
        }
    }


    public LoginMethod {
        Objects.requireNonNull(kind, "kind");
        options = options == null ? List.of() : List.copyOf(options);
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


    /** 고를 거리 가운데 그 글의 단추로 바꾼 방식이다. 고를 거리에 없으면 빈 값이다. */
    public Optional<LoginMethod> choose(String chosen) {
        return options.stream().filter(option -> option.label().equals(chosen)).findFirst()
            .map(option -> new LoginMethod(Kind.PROVIDER, option.label(), option.name(), option.site(), options));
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
            return read.kind() == Kind.SITE || named ? Optional.of(read) : Optional.empty();
        } catch (JacksonException | NullPointerException e) {
            return Optional.empty();
        }
    }


    public String toJson() {
        return JSON.writeValueAsString(this);
    }
}

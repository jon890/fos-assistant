package com.bifos.assistant.browser.login.domain;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 간편인증 카드 하나가 넣고 누를 화면 요소다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」). 비서가 도구 인자로 가리킨
 * 요소를 Control Plane 이 그 탭에서 읽어 서명과 화면 글로 바꾼 것이다. 모델이 쓴 이름은 없다. 넘기기 줄의 암호문 인자 칸에 둔다.
 *
 * <p>새로 연 인증 탭에서는 요소를 서명(태그, 종류, {@code name}, {@code id}, {@code autocomplete}, 이름표와 같은 것끼리의 차례)으로 다시 찾는다. 값은 없다.
 *
 * @param host 판정한 화면의 최상위 호스트. 값은 이 호스트의 화면에만 넣는다
 * @param apps 인증 앱 선택지
 * @param fields 본인 정보 칸
 * @param submit 인증 요청 단추
 * @param entry 간편인증 화면을 여는 단추나 탭. 없으면 null 이다
 * @param phonePrefix 휴대폰 번호의 앞 세 자리를 따로 고르는 칸. 없으면 null 이다. 번호 하나를 브라우저가 나눠 넣으므로 카드가 묻거나 저장하는 {@code fields} 에 두지 않는다
 * @param agree 값을 넣기 전에 켤 필수 동의. 무엇이 필수인지는 비서가 골랐다
 * @param radios 사이트가 스스로 골라도 켜진 채 보낼 라디오. 누르지 않는다
 */
public record SimpleAuthPlan(String host, List<Target> apps, List<Field> fields, Target submit, Target entry, Field phonePrefix, List<Target> agree,
    List<Radio> radios) {


    /** 도구 인자와 브라우저 요청에서 휴대폰 앞자리를 고르는 칸의 종류다. */
    public static final String PHONE_PREFIX = "phone_prefix";
    public static final String PHONE = "phone";
    private static final Pattern PHONE_DIGITS = Pattern.compile("\\d{11}");

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 결제 창에 넣으려고 화면 없이 받는 칸이다. 휴대폰 번호와 생년월일만 받는다. */
    private static final Set<String> SAVED_FOR_PAYMENT = Set.of("phone", "birth");

    public SimpleAuthPlan {
        apps = List.copyOf(apps);
        fields = List.copyOf(fields);
        // 동의 칸이 없던 때 적은 열린 카드에는 이 칸이 없다
        agree = agree == null ? List.of() : List.copyOf(agree);
        radios = radios == null ? List.of() : List.copyOf(radios);
    }


    /** 켜진 채 둘 라디오가 없는 화면이다. */
    public SimpleAuthPlan(String host, List<Target> apps, List<Field> fields, Target submit, Target entry, Field phonePrefix, List<Target> agree) {
        this(host, apps, fields, submit, entry, phonePrefix, agree, List.of());
    }


    /** 휴대폰 앞자리를 따로 고르지 않는 화면이다. */
    public SimpleAuthPlan(String host, List<Target> apps, List<Field> fields, Target submit, Target entry) {
        this(host, apps, fields, submit, entry, null);
    }


    /** 켤 동의가 없는 화면이다. */
    public SimpleAuthPlan(String host, List<Target> apps, List<Field> fields, Target submit, Target entry, Field phonePrefix) {
        this(host, apps, fields, submit, entry, phonePrefix, List.of());
    }


    /** 비서가 켜진 채 보내기로 한 라디오를 더한 계획이다. */
    public SimpleAuthPlan withRadios(List<Radio> accepted) {
        return new SimpleAuthPlan(host, apps, fields, submit, entry, phonePrefix, agree, accepted);
    }


    /**
     * 켜진 채 보낼 라디오 하나다.
     *
     * @param id 브라우저 서비스가 준 번호
     * @param label 묻는 글과 고른 값. 본인 정보를 가린 사이트의 글이고, 보낸 뒤 대화에 남긴다
     */
    public record Radio(String id, String label) {
    }


    /** 화면 요소 하나다. {@code label} 은 화면에서 읽은 이름표다. */
    public record Target(String signature, String label) {
    }

    /**
     * 본인 정보 칸 하나다.
     *
     * @param kind 칸의 종류({@code name}, {@code birth}, {@code gender_digit}, {@code rrn_back}, {@code phone}, {@code carrier})
     * @param options 고를 칸({@code select})이면 화면의 선택지 글이고, 글자 칸이면 빈 목록이다
     * @param digits 생년월일 칸이 묻는 자릿수(6이나 8). 저장한 값을 이 자릿수로 바꿔 넣는다. 모르면 null 이고 저장한 그대로 넣는다
     */
    public record Field(String kind, Target target, List<String> options, Integer digits) {

        public Field {
            options = List.copyOf(options);
        }


        public Field(String kind, Target target, List<String> options) {
            this(kind, target, options, null);
        }


        /** 고를 칸인가. */
        public boolean select() {
            return !options.isEmpty();
        }
    }


    /** 결제 창에 넣을 휴대폰 번호와 생년월일을 받아 저장만 하는 카드다. 누를 요소가 없어 화면에 넣지 않는다. */
    public static SimpleAuthPlan savedForPayment(String host) {
        return new SimpleAuthPlan(host, List.of(), List.of(
            new Field("phone", new Target(null, "휴대폰 번호 (숫자만)"), List.of()),
            new Field("birth", new Target(null, "생년월일 8자리 (예: 19900101)"), List.of())), null, null);
    }


    /** 화면에 넣지 않고 저장만 하는 카드인가. */
    public boolean savesOnly() {
        return submit == null && entry == null && apps.isEmpty() && kinds().equals(SAVED_FOR_PAYMENT);
    }


    /** 화면이 묻는 칸의 종류다. */
    public Set<String> kinds() {
        return fields.stream().map(Field::kind).collect(Collectors.toUnmodifiableSet());
    }


    /** 숫자만 남긴 그 번호를 이 화면에 넣을 수 있는가. 앞자리를 따로 고르는 화면이면 11자리이고 앞 세 자리가 선택지에 있어야 한다. */
    public boolean takesPhone(CharSequence digits) {
        return phonePrefix == null || (PHONE_DIGITS.matcher(digits).matches()
            && phonePrefix.options().stream().anyMatch(option -> option.contentEquals(digits.subSequence(0, 3))));
    }


    /** 그 이름표의 인증 앱 선택지다. */
    public Optional<Target> app(String label) {
        return apps.stream().filter(app -> app.label().equals(label)).findFirst();
    }


    public String json() {
        return JSON.writeValueAsString(this);
    }


    /** 넘기기 줄의 인자 글을 읽는다. 모양이 다르면 빈 값이다. */
    public static Optional<SimpleAuthPlan> parse(String json) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            SimpleAuthPlan plan = JSON.readValue(json, SimpleAuthPlan.class);
            return plan.host() == null || !plan.savesOnly() && (plan.submit() == null || plan.apps().isEmpty()) ? Optional.empty() : Optional.of(plan);
        } catch (JacksonException | NullPointerException ex) {
            return Optional.empty();
        }
    }


    @Override
    public String toString() {
        return "SimpleAuthPlan[apps=" + apps.size() + ", fields=" + fields.size() + ", 글 숨김]";
    }
}

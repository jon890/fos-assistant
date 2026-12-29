package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.shared.error.ApiException;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.json.JsonMapper;

/**
 * 간편인증 카드에 넣은 본인 정보의 UTF-8 바이트다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」). 칸 이름은
 * {@code name}, {@code birth}, {@code gender}, {@code gender_digit}, {@code rrn_back}(주민등록번호 뒷자리), {@code phone}, {@code carrier} 이고, {@code app} 은 고른
 * 인증 앱이다. 글로 만들지 않고 바이트로만 건네며, CDP 의 글자 넣기 인자를 만들 때만 글로 바꾼다.
 *
 * <p>{@link #toString()} 은 값을 내지 않는다. 다 쓴 쪽이 {@link #wipe()} 로 지운다.
 */
public final class SimpleAuthValues {

    /** 칸 하나의 UTF-8 바이트 상한이다. 본인 정보는 짧아 로그인 칸보다 작게 둔다. */
    public static final int MAX_VALUE_BYTES = 120;
    public static final String GENDER = "gender";
    /** 카드 본문에서 고른 인증 앱을 가리키는 칸이다. 저장할 때는 그 앱의 화면 이름으로 바꿔 둔다. */
    public static final String APP = "app";
    /** 화면 칸의 종류다. 도구 인자의 {@code kind} 와 카드 본문의 칸 이름이 같다. */
    public static final List<String> KINDS = List.of("name", "birth", GENDER, "gender_digit", "rrn_back", "phone", "carrier");
    /** 비서가 도구 인자로 적는 화면 칸의 종류다. 휴대폰 앞자리 칸은 휴대폰 번호에서 나누므로 카드가 묻거나 저장하지 않는다. */
    public static final List<String> FIELD_KINDS = Stream.concat(KINDS.stream(), Stream.of(SimpleAuthPlan.PHONE_PREFIX)).toList();
    /** 비밀번호 칸처럼 가리는 칸이다. 화면의 비밀 칸은 이 종류로만 받는다. */
    public static final String SECRET = "rrn_back";
    private static final Set<String> FIELDS = Stream.concat(KINDS.stream(), Stream.of(APP)).collect(Collectors.toUnmodifiableSet());
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Map<String, byte[]> values;


    public SimpleAuthValues(Map<String, byte[]> values) {
        this.values = new LinkedHashMap<>(values);
    }


    /**
     * 카드 API 본문과 저장한 본인 정보의 JSON 에서 칸을 바이트로 꺼낸다. 모르는 칸, 글이 아닌 값, 같은 칸 두 번, 상한을 넘는 값은 거절한다.
     *
     * @throws ApiException 모양이 틀리면 {@code VALIDATION_FAILED}. 메시지에 본문 조각을 넣지 않는다
     */
    public static SimpleAuthValues read(byte[] body) {
        return new SimpleAuthValues(LoginValues.parse(body, FIELDS, MAX_VALUE_BYTES));
    }


    /** 그 칸의 값이다. 넣지 않았거나 빈 칸은 빈 값이다. */
    public Optional<byte[]> get(String field) {
        return Optional.ofNullable(values.get(field)).filter(value -> value.length > 0);
    }


    /** 값이 있는 칸 이름이다. */
    public Set<String> fields() {
        return values.entrySet().stream().filter(entry -> entry.getValue().length > 0).map(Map.Entry::getKey)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }


    /** 받은 칸의 수다. 빈 칸도 센다. */
    public int size() {
        return values.size();
    }


    /** 이 값에 없는 칸만 {@code other} 에서 가져온 새 값이다. 두 쪽의 바이트를 복사해 담으므로 원본은 각자 지운다. */
    public SimpleAuthValues orElse(SimpleAuthValues other) {
        Map<String, byte[]> merged = new LinkedHashMap<>();
        other.values.forEach((field, value) -> merged.put(field, value.clone()));
        values.forEach((field, value) -> {
            if (value.length > 0) {
                Optional.ofNullable(merged.put(field, value.clone())).ifPresent(old -> Arrays.fill(old, (byte)0));
            }
        });
        return new SimpleAuthValues(merged);
    }


    /** 그 칸만 남기고 {@code app} 을 그 이름으로 바꾼 새 값이다. 저장할 때 화면이 물은 칸과 고른 앱의 이름만 둔다. */
    public SimpleAuthValues keeping(Set<String> kinds, byte[] appName) {
        Map<String, byte[]> kept = new LinkedHashMap<>();
        kept.put(APP, appName.clone());
        values.forEach((field, value) -> {
            if (kinds.contains(field) && value.length > 0) {
                kept.put(field, value.clone());
            }
        });
        return new SimpleAuthValues(kept);
    }


    /** 암호화할 JSON 의 UTF-8 바이트다. 값을 글로 만들지 않는다. 받은 쪽이 쓴 뒤 지운다. */
    public byte[] json() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (JsonGenerator generator = JSON.createGenerator(out)) {
            generator.writeStartObject();
            for (Map.Entry<String, byte[]> entry : values.entrySet()) {
                if (entry.getValue().length > 0) {
                    generator.writeName(entry.getKey());
                    generator.writeUTF8String(entry.getValue(), 0, entry.getValue().length);
                }
            }
            generator.writeEndObject();
        }
        return out.toByteArray();
    }


    /** 모든 값을 0 으로 덮는다. */
    public void wipe() {
        values.values().forEach(value -> Arrays.fill(value, (byte)0));
    }


    @Override
    public String toString() {
        return "SimpleAuthValues[값 숨김]";
    }
}

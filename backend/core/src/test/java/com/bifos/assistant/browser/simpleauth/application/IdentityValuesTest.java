package com.bifos.assistant.browser.simpleauth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan.Target;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityCarrier;
import com.bifos.assistant.shared.error.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 본인 정보 한 벌을 저장하는 모양과 화면마다 넣는 모양이다. 값은 모두 지어낸 것이다. */
class IdentityValuesTest {

    private static final Target TARGET = new Target("sig", "칸");


    private static SimpleAuthValues values(String... pairs) {
        Map<String, byte[]> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put(pairs[i], pairs[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return new SimpleAuthValues(values);
    }


    private static Map<String, String> texts(SimpleAuthValues values) {
        Map<String, String> texts = new LinkedHashMap<>();
        values.fields().forEach(kind -> texts.put(kind, new String(values.get(kind).orElseThrow(), StandardCharsets.UTF_8)));
        return texts;
    }


    private static SimpleAuthPlan plan(SimpleAuthPlan.Field... fields) {
        return new SimpleAuthPlan("auth.example.com", List.of(TARGET), List.of(fields), TARGET, null);
    }


    @Test
    @DisplayName("저장할 때 휴대폰과 생년월일은 숫자만, 통신사는 정한 이름으로 남기고 주민등록번호 뒷자리는 버린다")
    void normalizesWithoutResidentNumber() {
        assertThat(texts(IdentityValues.storable(values("name", "가짜이름", "birth", "1999-01-02", "gender_digit", "1", "rrn_back", "0000000", "phone",
            "010-0000-1234", "carrier", "SK텔레콤 알뜰폰", "app", "가짜톡"))))
                .containsOnly(Map.entry("name", "가짜이름"), Map.entry("birth", "19990102"), Map.entry("gender_digit", "1"), Map.entry("phone", "01000001234"),
                    Map.entry("carrier", "SKT_MVNO"), Map.entry("app", "가짜톡"));
    }


    @Test
    @DisplayName("날짜가 아닌 생년월일, 휴대폰이 아닌 번호, 알 수 없는 통신사, 빈칸뿐인 이름은 저장하지 않는다")
    void dropsUnusableValues() {
        assertThat(IdentityValues.storable(values("name", "  ", "birth", "19991301", "phone", "0212345678", "carrier", "아무통신", "gender_digit", "12")).fields())
            .isEmpty();
    }


    @Test
    @DisplayName("프로필에서 고친 값은 한 칸이라도 틀리거나 저장하지 않는 칸이 있거나 생년월일이 여섯 자리면 모두 거절한다")
    void rejectsWholeEdit() {
        assertThat(texts(IdentityValues.edited(values("birth", "1999.01.02")))).containsEntry("birth", "19990102");
        for (SimpleAuthValues bad : List.of(values(), values("name", "가짜이름", "phone", "123"), values("birth", "990102"), values("rrn_back", "0000000"),
            values("name", ""))) {
            assertThatThrownBy(() -> IdentityValues.edited(bad)).isInstanceOf(ApiException.class);
        }
    }


    @Test
    @DisplayName("저장한 여덟 자리 생년월일은 여섯 자리 칸에 잘라 넣고, 여섯 자리로는 여덟 자리 칸을 채우지 않아 다시 묻는다")
    void fitsBirthDigits() {
        SimpleAuthPlan six = plan(new SimpleAuthPlan.Field("birth", TARGET, List.of(), 6));
        SimpleAuthPlan eight = plan(new SimpleAuthPlan.Field("birth", TARGET, List.of(), 8));

        assertThat(texts(IdentityValues.fitted(six, values("birth", "19990102")))).containsEntry("birth", "990102");
        assertThat(texts(IdentityValues.fitted(eight, values("birth", "19990102")))).containsEntry("birth", "19990102");
        assertThat(IdentityValues.fitted(eight, values("birth", "990102")).fields()).isEmpty();
    }


    @Test
    @DisplayName("저장한 통신사는 화면마다 다른 선택지 글로 바꿔 넣고, 맞는 선택지가 없거나 둘이거나 글자로 적는 칸이면 묻는다")
    void fitsCarrierOption() {
        SimpleAuthValues saved = values("carrier", "SKT");

        assertThat(texts(IdentityValues.fitted(plan(carrier("SK텔레콤", "SK텔레콤 알뜰폰", "KT")), saved))).containsEntry("carrier", "SK텔레콤");
        assertThat(IdentityValues.fitted(plan(carrier("KT", "LG U+")), saved).fields()).isEmpty();
        assertThat(IdentityValues.fitted(plan(carrier("SKT", "SK텔레콤")), saved).fields()).isEmpty();
        assertThat(IdentityValues.fitted(plan(carrier()), saved).fields()).isEmpty();
    }


    private static SimpleAuthPlan.Field carrier(String... options) {
        return new SimpleAuthPlan.Field("carrier", TARGET, List.of(options));
    }


    @Test
    @DisplayName("더할 때 받은 칸만 바꾸고, 같은 날의 여섯 자리 생년월일은 여덟 자리를 덮지 않으며, 다른 날이면 바꾼다")
    void mergesOnlyGivenFields() {
        SimpleAuthValues before = values("name", "가짜이름", "birth", "19990102", "app", "가짜톡");

        assertThat(texts(IdentityValues.merged(before, values("birth", "990102", "phone", "01000001234", "app", "가짜패스"), EnumSet.noneOf(IdentityCarrier.class), Set.of())))
            .containsOnly(Map.entry("name", "가짜이름"), Map.entry("birth", "19990102"), Map.entry("phone", "01000001234"), Map.entry("app", "가짜패스"));
        assertThat(texts(IdentityValues.merged(before, values("birth", "990103"), EnumSet.noneOf(IdentityCarrier.class), Set.of()))).containsEntry("birth", "990103");
    }


    @Test
    @DisplayName("저장한 통신사가 그 화면에 없어 고른 통신사는 그때만 쓰고, 화면에 있는데 다른 것을 골랐으면 바꾼다")
    void keepsCarrierMissingFromScreen() {
        SimpleAuthValues before = values("carrier", "SKT_MVNO");
        SimpleAuthValues chosen = values("carrier", "SKT");

        assertThat(texts(IdentityValues.merged(before, chosen, EnumSet.of(IdentityCarrier.SKT, IdentityCarrier.KT), Set.of()))).containsEntry("carrier", "SKT_MVNO");
        assertThat(texts(IdentityValues.merged(before, chosen, EnumSet.of(IdentityCarrier.SKT, IdentityCarrier.SKT_MVNO), Set.of()))).containsEntry("carrier", "SKT");
    }


    @Test
    @DisplayName("알뜰폰을 구분하지 않는 화면에서 고른 통신사는 이미 저장한 통신사가 있든 없든 저장하지 않고, 구분하는 화면에서 고르거나 알뜰폰을 골랐으면 저장한다")
    void doesNotKeepAmbiguousCarrier() {
        SimpleAuthValues chosen = values("carrier", "SKT");

        assertThat(IdentityValues.merged(values(), chosen, EnumSet.of(IdentityCarrier.SKT, IdentityCarrier.KT), Set.of()).fields()).isEmpty();
        assertThat(texts(IdentityValues.merged(values("carrier", "KT"), chosen, EnumSet.of(IdentityCarrier.SKT, IdentityCarrier.KT), Set.of())))
            .as("카드가 이번에만 쓴다고 알린 값은 저장한 통신사를 바꾸지 않는다").containsEntry("carrier", "KT");
        assertThat(texts(IdentityValues.merged(values(), chosen, EnumSet.of(IdentityCarrier.SKT, IdentityCarrier.SKT_MVNO), Set.of()))).containsEntry("carrier", "SKT");
        assertThat(texts(IdentityValues.merged(values(), values("carrier", "SKT_MVNO"), EnumSet.of(IdentityCarrier.SKT_MVNO), Set.of()))).containsEntry("carrier", "SKT_MVNO");
    }


    @ParameterizedTest(name = "{0} 은 {1}")
    @CsvSource({"SKT,SKT", "SK텔레콤,SKT", "KT,KT", "LG U+,LGU", "LG유플러스,LGU", "SKT 알뜰폰,SKT_MVNO", "KT(알뜰폰),KT_MVNO", "LGU+ 알뜰폰,LGU_MVNO", "LGU_MVNO,LGU_MVNO",
        "SKT_MVNO,SKT_MVNO"})
    @DisplayName("화면마다 다른 통신사 글을 같은 통신사로 읽는다")
    void readsCarrierLabels(String label, IdentityCarrier carrier) {
        assertThat(IdentityCarrier.of(label)).contains(carrier);
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource({"알뜰폰", "통신사 선택", "SKT/KT/LGU+"})
    @DisplayName("통신사가 하나로 정해지지 않는 글은 추측하지 않는다")
    void doesNotGuessCarrier(String label) {
        assertThat(IdentityCarrier.of(label)).isEmpty();
    }
}

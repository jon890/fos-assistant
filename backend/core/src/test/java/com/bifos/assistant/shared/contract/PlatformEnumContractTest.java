package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityGender;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityKind;
import java.util.Arrays;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 플랫폼 영역의 enum 스키마가 Java 가 내는 값과 같은 집합인지 본다. Java 에 값을 더하고 계약을 고치지 않으면 실패한다. */
class PlatformEnumContractTest {

    @Test
    @DisplayName("저장한 계좌의 주인 구분의 계약 값이 AccountOwner 이름과 같다")
    void savedAccountOwnerMatchesJava() {
        assertThat(ReadOnlyContract.schemas().get("SavedAccountOwner").getEnum().stream().filter(Objects::nonNull).map(Object::toString))
            .containsExactlyInAnyOrderElementsOf(Arrays.stream(AccountOwner.values()).map(Enum::name).toList());
    }


    @Test
    @DisplayName("본인 정보의 칸 종류와 성별의 계약 값이 Java 의 이름과 같다")
    void identityEnumsMatchJava() {
        assertThat(ReadOnlyContract.schemas().get("IdentityKind").getEnum().stream().map(Object::toString))
            .containsExactlyInAnyOrderElementsOf(Arrays.stream(IdentityKind.values()).map(Enum::name).toList());
        assertThat(ReadOnlyContract.schemas().get("IdentityGender").getEnum().stream().map(Object::toString))
            .containsExactlyInAnyOrderElementsOf(Arrays.stream(IdentityGender.values()).map(Enum::name).toList());
    }
}

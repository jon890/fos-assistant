package com.bifos.assistant.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.application.LoginValueSaving;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 받은 로그인 값의 저장({@link SavedLogins} 의 {@code save}, {@code saveUnfinished})을 저장 검사({@link LoginValueSaving})만 부르는지 본다. 다른 곳이 바로 부르면 금융 사이트의
 * 값이 저장될 수 있다(docs/features/connectors/card-statement/design.md 의 「지키는 규칙」).
 */
@Tag("architecture")
@DisplayName("로그인 값을 저장하는 곳")
class SavedLoginCallersTest {

    private static final Set<String> SAVES = Set.of("save", "saveUnfinished");

    private static final ArchRule ONLY_VALUE_SAVING_SAVES = noClasses()
        .that()
        .doNotBelongToAnyOf(LoginValueSaving.class, SavedLogins.class)
        .should()
        .accessTargetWhere(describe("SavedLogins 의 저장", access -> access instanceof JavaCall<?> && access.getTargetOwner().isEquivalentTo(SavedLogins.class)
            && SAVES.contains(access.getTarget().getName())))
        .as("SavedLogins 의 저장은 LoginValueSaving 만 부른다");


    @Test
    @DisplayName("운영 코드에서 저장 검사 말고는 로그인 값을 바로 저장하지 않는다")
    void onlyLoginValueSavingSaves() {
        JavaClasses main = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages("com.bifos.assistant");

        assertThat(main.contain(SavedLogins.class)).isTrue();
        ONLY_VALUE_SAVING_SAVES.check(main);
    }


    @Test
    @DisplayName("저장 검사를 지나지 않고 바로 저장하는 코드를 찾아낸다")
    void findsDirectSave() {
        JavaClasses direct = new ClassFileImporter().importClasses(DirectSave.class, SavedLogins.class);

        assertThat(ONLY_VALUE_SAVING_SAVES.evaluate(direct).hasViolation()).isTrue();
    }


    /** 규칙이 막아야 할 호출의 보기다. */
    private static final class DirectSave {

        private static void save(SavedLogins savedLogins) {
            savedLogins.save(1L, "example.com", "login.example.com", null, null);
        }
    }
}

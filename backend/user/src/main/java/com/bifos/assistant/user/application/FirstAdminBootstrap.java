package com.bifos.assistant.user.application;

import com.bifos.assistant.user.config.FirstAdminProperties;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/**
 * 허용 목록이 비었으면 설정값의 첫 사람을 한 번 넣는다.
 *
 * <p>관리 화면은 {@code ADMIN} 만 부를 수 있는데 그 {@code ADMIN} 도 허용 목록에 있어야 로그인해 생긴다. 첫 사람은 화면으로 넣을 수 없어
 * 기동 때 설정값으로 넣는다. 넣는 길은 관리 화면과 같은 {@link PersonRegistrar} 라서 표 구조와 profile 만드는 순서가 한 곳에 있다.
 *
 * <p>여러 인스턴스가 함께 떠서 둘 다 빈 목록을 읽어도 두 번 들어가지 않는다. 늦은 쪽은 메일 주소 유일 제약이나 그 앞의 중복 검사에 걸려 아무것도
 * 넣지 않고 끝난다. 실패해도 기동을 멈추지 않는다. 목록이 여전히 비어 있으면 다음 기동이 다시 시도한다.
 *
 * <p>메일 주소는 로그에 남기지 않는다. 넣었다는 사실과 실패한 까닭의 종류만 남긴다.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class FirstAdminBootstrap implements ApplicationRunner {

    private final FirstAdminProperties properties;
    private final AllowedPersonRepository people;
    private final PersonRegistrar registrar;


    @Override
    public void run(ApplicationArguments args) {
        bootstrap();
    }


    /** @return 이번에 넣었으면 참 */
    public boolean bootstrap() {
        if (!properties.isEmpty() && !properties.isComplete()) {
            log.warn("첫 관리자 설정의 메일 주소, 표시 이름, profile 가운데 빠진 값이 있어 넣지 않는다");
            return false;
        }
        if (people.count() > 0) {
            return false;
        }
        if (properties.isEmpty()) {
            log.warn("허용 목록이 비었고 첫 관리자 설정도 없어 아무도 로그인할 수 없다");
            return false;
        }
        try {
            registrar.register(properties.email(), properties.displayName(), properties.hermesProfile());
        } catch (ApiException e) {
            if (e.code() == ErrorCode.PERSON_EMAIL_TAKEN || e.code() == ErrorCode.PERSON_PROFILE_TAKEN) {
                log.info("다른 인스턴스가 먼저 첫 관리자를 넣어 건너뛴다 code={}", e.code());
            } else {
                log.warn("첫 관리자를 넣지 못했다 code={}", e.code());
            }
            return false;
        } catch (DataIntegrityViolationException e) {
            log.info("다른 인스턴스가 먼저 첫 관리자를 넣어 건너뛴다");
            return false;
        } catch (RuntimeException e) {
            log.warn("첫 관리자를 넣지 못했다 exception={}", e.getClass().getName());
            return false;
        }
        log.info("허용 목록이 비어 있어 설정값의 첫 관리자를 넣었다");
        return true;
    }
}

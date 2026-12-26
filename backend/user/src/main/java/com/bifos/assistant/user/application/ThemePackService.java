package com.bifos.assistant.user.application;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자가 고른 화면의 테마 팩 이름을 계정에 저장한다(docs/features/platform/ui-redesign/design.md 「저장 API(2단계)」). 이름이 팩 목록에 있는지는 웹이
 * 확인한다.
 */
@Service
@RequiredArgsConstructor
public class ThemePackService {

    private final AppUserRepository users;


    /** 고른 적이 없으면 null 이다. */
    @Transactional(readOnly = true)
    public String find(Long userId) {
        return users.findById(userId).map(AppUser::themePack).orElse(null);
    }


    /** 이름을 저장하고 저장된 이름을 돌려준다. 그 사이 사용자가 지워졌으면 UNAUTHENTICATED 다. */
    @Transactional
    public String choose(Long userId, String themePack) {
        if (users.updateThemePack(userId, themePack) == 0) {
            throw userGone();
        }
        return themePack;
    }


    /** 고른 적이 없을 때만 저장한다. 이미 골랐으면 바꾸지 않고 저장돼 있던 이름을 돌려준다. 그 사이 사용자가 지워졌으면 UNAUTHENTICATED 다. */
    @Transactional
    public String chooseIfUnset(Long userId, String themePack) {
        if (users.updateThemePackIfUnset(userId, themePack) > 0) {
            return themePack;
        }
        return users.findByIdForUpdate(userId).map(AppUser::themePack).orElseThrow(ThemePackService::userGone);
    }


    /** 인증을 지난 뒤 사용자 정리가 줄을 지운 때다. 저장하지 못한 이름을 저장된 것처럼 돌려주지 않는다. */
    private static ApiException userGone() {
        return new ApiException(ErrorCode.UNAUTHENTICATED, "the user no longer exists");
    }
}

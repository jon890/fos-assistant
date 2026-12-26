package com.bifos.assistant.user.presentation;

import com.bifos.assistant.shared.auth.CurrentUser;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 로그인한 사용자 자신을 보이는 모양이다.
 *
 * <p>컨트롤러는 경로와 권한만 맡고 화면에 나가는 모양은 여기 둔다. 같은 저장소의 {@code ChatDtos} 와
 * {@code MemoryDtos} 가 같은 규칙을 따른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UserDtos {

    /** 저장하는 팩 이름의 꼴이다. 목록에 있는 이름인지는 웹이 확인한다. */
    private static final String THEME_PACK = "[a-z0-9-]{1,32}";


    /** {@code themePack} 은 고른 적이 없으면 null 이다. */
    public record MeView(Long id, String email, String displayName, String role, String themePack) {
        static MeView from(CurrentUser user, String themePack) {
            return new MeView(
                user.id(), user.email(), user.displayName(), user.role().name(), themePack);
        }
    }

    /** {@code onlyIfUnset} 이 참이면 고른 적이 없을 때만 저장한다. 없으면 거짓이다. */
    public record ThemePackRequest(@NotNull @Pattern(regexp = THEME_PACK) String themePack, Boolean onlyIfUnset) {
    }

    public record ThemePackView(String themePack) {
    }
}

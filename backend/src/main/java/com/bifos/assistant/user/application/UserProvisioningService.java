package com.bifos.assistant.user.application;

import com.bifos.assistant.user.application.port.FirstSignInListener;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 부르는 사람을 저장된 사용자로 바꾼다.
 *
 * <p>웹 계층은 허용 목록에 있는 주소에만 토큰을 만들어 준다. 그래서 처음 들어온 사람이 그룹을 열고 그
 * 그룹의 관리자가 된다.
 *
 * <p>사용자를 새로 만드는 그 순간에 그 사람의 에이전트도 함께 만든다. 자기만 보는 에이전트는 주인이
 * 있어야 하는데, 주인은 그 사람이 로그인하기 전에는 존재하지 않기 때문이다. 순서와 어긋나는 지점은
 * {@code docs/features/platform/users/README.md} 의 「사람을 더할 때」가 갖는다.
 */
@Service
@RequiredArgsConstructor
public class UserProvisioningService {

    /** 지금은 그룹이 하나뿐이다. 그룹을 여럿 두려면 이 값을 조회로 바꾼다. */
    public static final long DEFAULT_GROUP_ID = 1L;

    private final AppUserRepository users;
    /** 첫 로그인을 듣는 쪽이다. 에이전트를 만드는 쪽이 먼저 돌고(순서 값이 작다), 그 뒤 아침 브리핑 줄을 만드는 쪽이 돈다. */
    private final List<FirstSignInListener> firstSignIn;


    /**
     * 그 메일 주소의 사용자를 찾고, 없으면 만든다.
     *
     * <p>{@code ControlPlaneJwtFilter} 가 {@code AllowedUserResolver} 를 거쳐 매 요청 부른다. 그래서
     * **에이전트를 만들려고 시도하는 것은 사용자를 새로 저장하는 그 순간뿐이다.**
     *
     * <p>에이전트는 {@link FirstSignInListener} 를 구현한 쪽이 만든다. 허용 목록에서 그 사람을 찾지
     * 못하면 사용자만 만들고 에이전트는 만들지 않는다. 그런 사람과, 첫 로그인이 모델을 읽던 때에 에이전트 없이 들어온 사람은
     * 관리자가 기존 에이전트 등록 화면에서 만든다. 그때는 그 사람의 {@code app_user} 가 이미 있어
     * 주인을 지정할 수 있다.
     */
    @Transactional
    public AppUser resolve(String email, String displayName) {
        return users.findByEmail(email).orElseGet(() -> createUser(email, displayName));
    }


    private AppUser createUser(String email, String displayName) {
        AppUser created = users.save(AppUser.of(email, displayName, DEFAULT_GROUP_ID, firstUserRole()));
        firstSignIn.forEach(listener -> listener.onUserCreated(created, email));
        return created;
    }


    private UserRole firstUserRole() {
        return users.existsByGroupId(DEFAULT_GROUP_ID) ? UserRole.MEMBER : UserRole.ADMIN;
    }
}

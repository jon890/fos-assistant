package com.bifos.assistant.user.application;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사용자가 고른 비서 아바타 팩의 이름을 계정에 저장한다(docs/features/chat/assistant-avatars/design.md 「저장」). 이름이 팩 목록에 있는지는 웹이 확인한다. */
@Service
@RequiredArgsConstructor
public class AvatarPackService {

    private final AppUserRepository users;


    /** 고른 적이 없으면 null 이다. */
    @Transactional(readOnly = true)
    public String find(Long userId) {
        return users.findById(userId).map(AppUser::avatarPack).orElse(null);
    }


    /** 이름을 저장하고 저장된 이름을 돌려준다. 그 사이 사용자가 지워졌으면 UNAUTHENTICATED 다. */
    @Transactional
    public String choose(Long userId, String avatarPack) {
        if (users.updateAvatarPack(userId, avatarPack) == 0) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "the user no longer exists");
        }
        return avatarPack;
    }
}

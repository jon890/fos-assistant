package com.bifos.assistant.user.presentation;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.user.application.AvatarPackService;
import com.bifos.assistant.user.application.ThemePackService;
import com.bifos.assistant.user.presentation.UserDtos.AvatarPackRequest;
import com.bifos.assistant.user.presentation.UserDtos.AvatarPackView;
import com.bifos.assistant.user.presentation.UserDtos.MeView;
import com.bifos.assistant.user.presentation.UserDtos.ThemePackRequest;
import com.bifos.assistant.user.presentation.UserDtos.ThemePackView;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me")
@RequiredArgsConstructor
public class MeController {
    private final CurrentUserProvider currentUser;
    private final ThemePackService themePacks;
    private final AvatarPackService avatarPacks;


    @GetMapping
    public MeView read() {
        CurrentUser user = currentUser.require();
        return MeView.from(user, themePacks.find(user.id()), avatarPacks.find(user.id()));
    }


    /** 요청자의 행만 바꾼다. 누구의 팩인지는 로그인에서만 정한다. */
    @PutMapping("/theme-pack")
    public ThemePackView chooseThemePack(@Valid @RequestBody ThemePackRequest request) {
        Long userId = currentUser.require().id();
        return new ThemePackView(Boolean.TRUE.equals(request.onlyIfUnset())
            ? themePacks.chooseIfUnset(userId, request.themePack())
            : themePacks.choose(userId, request.themePack()));
    }


    /** 요청자의 행만 바꾼다. 누구의 팩인지는 로그인에서만 정한다. */
    @PutMapping("/avatar-pack")
    public AvatarPackView chooseAvatarPack(@Valid @RequestBody AvatarPackRequest request) {
        return new AvatarPackView(avatarPacks.choose(currentUser.require().id(), request.avatarPack()));
    }
}

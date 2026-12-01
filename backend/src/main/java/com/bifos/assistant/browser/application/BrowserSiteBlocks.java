package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.GroupSettingStore;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.domain.GroupSetting;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 관리자가 그룹마다 더하는 막는 사이트다(docs/features/browser/agent-browser/design.md 의 「PR4 관리자가 더하는 막는 사이트」).
 *
 * <p>{@code group_setting} 의 {@link #KEY} 에 둔다. 줄이 없으면 더한 사이트가 없다. 줄을 읽지 못하거나 버전이 다르면 모든 사이트를 막는다. 관리자가
 * 더한 목록을 잃고 여는 쪽으로 틀리지 않게 하려는 것이다. 판정은 기본 목록({@link BlockedSites#DEFAULTS})과 합친다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserSiteBlocks {

    public static final String KEY = GroupSetting.BROWSER_BLOCKED_SITES;
    /** 그룹이 더할 수 있는 사이트 수의 상한이다. */
    public static final int MAX_SITES = 200;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 지금 쓰는 JSON 의 버전이다. 모양을 바꾸면 올리고 옛 버전을 읽는 길을 함께 둔다. */
    private static final int VERSION = 1;

    private final GroupSettingStore settings;
    private final AppUserRepository users;


    /** 저장하는 JSON 의 모양이다. 칸 이름이 저장되므로 바꾸려면 버전을 올린다. */
    private record Stored(int version, List<String> sites) {
    }


    /** 그 사용자에게 막는 사이트인지 판정한다. 한 동작에 한 번 만들어 쓴다. 사용자를 찾지 못하면 모든 사이트를 막는다. */
    public Predicate<String> forUser(Long userId) {
        Optional<List<String>> extra = users.findById(userId).map(AppUser::groupId).flatMap(this::stored);
        if (extra.isEmpty()) {
            return url -> true;
        }
        List<String> sites = extra.get();
        return url -> BlockedSites.blocked(url, sites);
    }


    /**
     * 그 사용자에게 로그인 정보를 저장하거나 넣지 않을 사이트인지 판정한다({@link BlockedSites#loginBlocked}). 사용자를 찾지 못하거나 관리자
     * 목록을 읽지 못하면 모든 사이트를 막는다.
     */
    public Predicate<String> loginForUser(Long userId) {
        Optional<List<String>> extra = users.findById(userId).map(AppUser::groupId).flatMap(this::stored);
        if (extra.isEmpty()) {
            return url -> true;
        }
        List<String> sites = extra.get();
        return url -> BlockedSites.loginBlocked(url, sites);
    }


    /** 저장소의 기본 목록이다. 관리자 화면이 접어 보인다. */
    public List<String> defaults() {
        return BlockedSites.DEFAULTS;
    }


    /** 그룹이 더한 사이트다. 읽지 못해 모든 사이트를 막는 중이면 빈 값이다. 관리자 화면이 그릴 때 쓴다. */
    public Optional<List<String>> sites(Long groupId) {
        return stored(groupId);
    }


    /**
     * 그룹이 더한 사이트를 통째로 바꾼다. 항목은 {@link BlockedSites#site} 로 바꾸고 같은 이름은 하나로 합친다.
     *
     * @throws ApiException 모양이 맞지 않는 항목이 있거나 {@value #MAX_SITES} 개를 넘으면 {@code BROWSER_BLOCKED_SITE_INVALID}
     */
    public List<String> replace(Long groupId, List<String> inputs) {
        if (inputs.size() > MAX_SITES) {
            throw new ApiException(ErrorCode.BROWSER_BLOCKED_SITE_INVALID, "too many blocked sites");
        }
        TreeSet<String> sites = new TreeSet<>();
        for (String input : inputs) {
            sites.add(BlockedSites.site(input)
                .orElseThrow(() -> new ApiException(ErrorCode.BROWSER_BLOCKED_SITE_INVALID, "blocked site is not a host name")));
        }
        List<String> saved = new ArrayList<>(sites);
        settings.write(groupId, KEY, JSON.writeValueAsString(new Stored(VERSION, saved)));
        return saved;
    }


    /** 줄이 없으면 빈 목록, 읽지 못하면 빈 값이다. */
    private Optional<List<String>> stored(Long groupId) {
        Optional<String> value = settings.read(groupId, KEY);
        if (value.isEmpty()) {
            return Optional.of(List.of());
        }
        try {
            Stored stored = JSON.readValue(value.get(), Stored.class);
            if (stored.version() != VERSION || stored.sites() == null) {
                log.warn("browser blocked sites setting has an unknown shape groupId={}", groupId);
                return Optional.empty();
            }
            return Optional.of(List.copyOf(stored.sites()));
        } catch (JacksonException ex) {
            log.warn("browser blocked sites setting is unreadable groupId={} kind={}", groupId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}

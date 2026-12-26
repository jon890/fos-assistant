package com.bifos.assistant.quality.upload.application;

import com.bifos.assistant.crypto.domain.ServerSecretRecord;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.quality.upload.application.dto.EvalImportTokenState;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 로컬 결과를 올리는 일만 할 수 있는 인증값이다. 그룹마다 하나를 서버 비밀값으로 두고, 값이 곧 결과를 넣을 그룹을 정한다
 * (docs/features/admin/admin-eval-service/design.md 의 「로컬 결과 모으기」).
 *
 * <p>값이나 요청의 머리말을 로그와 오류에 넣지 않는다. 상태를 읽고 바꾸는 메서드는 관리자인지를 부르는 쪽이 먼저 확인한다.
 */
@Service
@RequiredArgsConstructor
public class EvalImportTokens {

    /** 서버 비밀값의 이름이다. 뒤에 그룹 번호가 붙는다. */
    static final String SECRET_PREFIX = "eval_import:";
    /** 짧은 값은 맞혀 볼 수 있어 받지 않는다. */
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{32,200}");
    private static final String BEARER = "Bearer ";

    private final ServerSecrets secrets;


    public EvalImportTokenState state(CurrentUser admin) {
        return secrets.find(name(admin.groupId()))
            .filter(ServerSecretRecord::set)
            .map(found -> new EvalImportTokenState(true, found.updatedAt()))
            .orElseGet(() -> new EvalImportTokenState(false, null));
    }


    /**
     * 값을 넣거나 바꾼다. 앞 값은 바로 거절된다.
     *
     * @throws ApiException 값의 모양이 틀리면 {@code VALIDATION_FAILED}, KEK 가 없으면 {@code SECRET_STORE_UNAVAILABLE}
     */
    public EvalImportTokenState write(CurrentUser admin, String token) {
        if (token == null || !TOKEN.matcher(token).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the token must be 32 to 200 letters, digits, - or _");
        }
        secrets.write(name(admin.groupId()), token, Map.of(), admin.id());
        return state(admin);
    }


    public void clear(CurrentUser admin) {
        secrets.clear(name(admin.groupId()), admin.id());
    }


    /**
     * 머리말의 값이 묶인 그룹을 찾는다. 줄마다 시간 차이 없이 비교하고, 맞는 그룹이 하나가 아니면 거절한다. 두 그룹이 같은 값을 넣었으면 어느 그룹의 결과인지
     * 알 수 없다.
     *
     * @throws ApiException {@code UNAUTHENTICATED}
     */
    public Long authenticate(String authorization) {
        if (authorization != null && authorization.startsWith(BEARER) && TOKEN.matcher(authorization.substring(BEARER.length())).matches()) {
            byte[] given = authorization.substring(BEARER.length()).getBytes(StandardCharsets.UTF_8);
            List<Long> groups = secrets.findByPrefix(SECRET_PREFIX).stream()
                .filter(ServerSecretRecord::set)
                .map(ServerSecretRecord::name)
                .filter(name -> matches(name, given))
                .map(name -> Long.valueOf(name.substring(SECRET_PREFIX.length())))
                .toList();
            if (groups.size() == 1) {
                return groups.getFirst();
            }
        }
        throw new ApiException(ErrorCode.UNAUTHENTICATED, "eval import authentication rejected");
    }


    private boolean matches(String name, byte[] given) {
        return secrets.read(name).map(value -> MessageDigest.isEqual(value.getBytes(StandardCharsets.UTF_8), given)).orElse(false);
    }


    private static String name(Long groupId) {
        return SECRET_PREFIX + groupId;
    }
}

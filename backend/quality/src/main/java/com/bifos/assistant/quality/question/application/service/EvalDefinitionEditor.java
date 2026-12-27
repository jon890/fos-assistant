package com.bifos.assistant.quality.question.application.service;

import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.question.application.dto.EvalDefinitionDetail;
import com.bifos.assistant.quality.question.application.dto.EvalDefinitionProblem;
import com.bifos.assistant.quality.question.application.dto.EvalDefinitionRow;
import com.bifos.assistant.quality.question.application.dto.PendingAction;
import com.bifos.assistant.quality.question.domain.BundleFile;
import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.bifos.assistant.quality.question.domain.DefinitionRejectedException;
import com.bifos.assistant.quality.question.domain.DefinitionVersion;
import com.bifos.assistant.quality.question.domain.EvalDefinition;
import com.bifos.assistant.quality.question.domain.InvalidDefinitionException;
import com.bifos.assistant.quality.question.domain.StoredDefinition;
import com.bifos.assistant.quality.question.domain.type.DefinitionKind;
import com.bifos.assistant.quality.question.domain.type.DefinitionReason;
import com.bifos.assistant.quality.question.domain.type.DefinitionState;
import com.bifos.assistant.quality.question.infra.repository.EvalDefinitionStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.UserDisplayNameService;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * 관리자가 평가 묶음과 문항을 배포 없이 더하고, 고치고, 되돌린다(docs/features/admin/admin-eval-service/design.md 의 「문항의 저장과 개발 PR」).
 *
 * <p>글의 검사는 기동과 CI 가 쓰는 {@link EvalBundles} 를 그대로 부른다. 지우기는 없고, 글에 {@code resting} 을 적어 쉬게 한다. 관리자인지는 부르는 쪽이 먼저
 * 확인한다.
 */
@Service
@RequiredArgsConstructor
public class EvalDefinitionEditor {

    /** 경로와 응답에서 묶음의 글을 가리키는 자리다. 문항의 id 는 {@code _} 로 시작하지 못해 겹치지 않는다. */
    public static final String BUNDLE = "_bundle";

    private final EvalDefinitionStore store;
    private final EvalBundles bundles;
    private final UserDisplayNameService names;


    public List<EvalDefinitionRow> list() {
        List<StoredDefinition> all = store.findStored();
        Map<Long, String> people = people(all.stream().map(StoredDefinition::current));
        return all.stream().collect(Collectors.groupingBy(each -> each.definition().bundle())).entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .flatMap(bundle -> {
                Map<String, EvalDefinitionProblem> problems = problems(bundle.getValue());
                return bundle.getValue().stream().map(each -> row(each, problems.get(each.definition().question()), people));
            })
            .toList();
    }


    /** @throws ApiException 없으면 {@code QUALITY_EVAL_NOT_FOUND} */
    public EvalDefinitionDetail get(String bundle, String question) {
        List<StoredDefinition> all = store.findStored(bundle);
        StoredDefinition found = require(all, bundle, question);
        List<DefinitionVersion> versions = store.findVersions(found.definition().id());
        Map<Long, String> people = people(versions.stream());
        return new EvalDefinitionDetail(row(found, problems(all).get(found.definition().question()), people), found.current().body().node(),
            found.pending() == null ? null : new EvalDefinitionDetail.Pending(found.pending().rev(), found.pending().body().node()),
            versions.stream().map(version -> new EvalDefinitionDetail.Version(version.version(), version.body().node(), version.reason(),
                version.restoredFrom(), name(version, people), version.createdAt())).toList());
    }


    /**
     * 묶음이나 문항을 첫 버전으로 더한다. 문항은 묶음의 맨 뒤에 둔다.
     *
     * @throws ApiException 글이 틀리면 {@code EVAL_DEFINITION_INVALID}, 문항을 더할 묶음이 없으면 {@code QUALITY_EVAL_BUNDLE_UNKNOWN}, 같은 이름이 이미 있으면
     * {@code EVAL_DEFINITION_CHANGED}
     */
    public EvalDefinitionDetail add(CurrentUser admin, DefinitionKind kind, String bundle, JsonNode given) {
        return edit(() -> {
            DefinitionBody body = body(bundle, given);
            if (kind == DefinitionKind.BUNDLE) {
                bundles.readBundle(bundle, body);
                store.add(bundle, "", body, 0, admin.id());
                return BUNDLE;
            }
            store.lockBundle(bundle);
            List<StoredDefinition> siblings = store.findStored(bundle);
            if (siblings.stream().noneMatch(each -> each.definition().bundle().equals(bundle))) {
                throw new ApiException(ErrorCode.QUALITY_EVAL_BUNDLE_UNKNOWN, "no such eval bundle");
            }
            String question = body.node().path("id").asString("");
            if (siblings.stream().anyMatch(each -> each.definition().question().equals(question) && !question.isEmpty())) {
                throw changed();
            }
            checkQuestion(bundle, question, body, siblings);
            store.add(bundle, question, body, 1 + siblings.stream().mapToInt(each -> each.definition().position()).max().orElse(0), admin.id());
            return question;
        }, bundle);
    }


    /**
     * 고친 글로 새 버전을 만든다. 지금 글과 같으면 만들지 않는다.
     *
     * @param version 화면이 읽은 버전
     * @throws ApiException 없으면 {@code QUALITY_EVAL_NOT_FOUND}, 읽은 버전이 지금과 다르면 {@code EVAL_DEFINITION_CHANGED}, 글이 틀리면
     * {@code EVAL_DEFINITION_INVALID}
     */
    public EvalDefinitionDetail save(CurrentUser admin, String bundle, String question, int version, JsonNode given) {
        return change(bundle, question, version, (found, siblings) -> revise(found, siblings, body(bundle, given), DefinitionReason.EDIT, null, admin));
    }


    /**
     * 앞 버전의 글로 새 버전을 만든다. 앞 버전은 그대로 남는다.
     *
     * @param toVersion 되돌릴 버전
     * @throws ApiException {@link #save} 와 같다. 되돌릴 버전이 없으면 {@code QUALITY_EVAL_NOT_FOUND}
     */
    public EvalDefinitionDetail restore(CurrentUser admin, String bundle, String question, int version, int toVersion) {
        return change(bundle, question, version, (found, siblings) -> {
            DefinitionVersion before = store.findVersions(found.definition().id()).stream().filter(each -> each.version() == toVersion).findFirst()
                .orElseThrow(EvalDefinitionEditor::notFound);
            revise(found, siblings, before.body(), DefinitionReason.RESTORE, toVersion, admin);
        });
    }


    /**
     * 기다리는 개발 PR 의 글을 받거나 버린다. 어느 쪽이든 그 글을 반영한 것으로 적어 다음 배포가 다시 묻지 않는다.
     *
     * @param pendingRev 화면이 읽은 기다리는 글의 번호
     * @throws ApiException {@link #save} 와 같다. 기다리는 글이 없거나 읽은 것과 다르면 {@code EVAL_DEFINITION_CHANGED}
     */
    public EvalDefinitionDetail resolvePending(CurrentUser admin, String bundle, String question, int version, int pendingRev, PendingAction action) {
        return change(bundle, question, version, (found, siblings) -> {
            BundleFile.Entry pending = found.pending();
            if (pending == null || pending.rev() != pendingRev) {
                throw changed();
            }
            if (action == PendingAction.ACCEPT) {
                revise(found, siblings, pending.body(), DefinitionReason.DEPLOY, null, admin);
            }
            store.markApplied(found.definition().id(), pending);
        });
    }


    /** 고칠 것과 같은 묶음의 지금 글을 받아 저장한다. */
    @FunctionalInterface
    private interface Change {
        void apply(StoredDefinition found, List<StoredDefinition> siblings);
    }


    private EvalDefinitionDetail change(String bundle, String question, int version, Change change) {
        return edit(() -> {
            store.lockBundle(bundle);
            List<StoredDefinition> siblings = store.findStored(bundle);
            StoredDefinition found = require(siblings, bundle, question);
            if (found.definition().currentVersion() != version) {
                throw changed();
            }
            change.apply(found, siblings);
            return question;
        }, bundle);
    }


    /** 트랜잭션 하나로 저장하고 저장한 것을 다시 읽는다. 함께 온 요청에 졌거나 검사에 걸리면 아무것도 저장하지 않는다. */
    private EvalDefinitionDetail edit(Supplier<String> work, String bundle) {
        try {
            return get(bundle, store.inTransaction(() -> checked(work)));
        } catch (DuplicateKeyException | ConcurrencyFailureException ex) {
            throw new ApiException(ErrorCode.EVAL_DEFINITION_CHANGED, "the evaluation definition was changed by another request", ex);
        }
    }


    /** 저장소를 지나기 전에 바꾼다. Spring 이 {@code @Repository} 에서 나온 {@link IllegalStateException} 을 DB 오류로 바꿔 칸의 자리를 잃는다. */
    private static String checked(Supplier<String> work) {
        try {
            return work.get();
        } catch (InvalidDefinitionException ex) {
            throw new DefinitionRejectedException(ex);
        }
    }


    private void revise(StoredDefinition found, List<StoredDefinition> siblings, DefinitionBody body, DefinitionReason reason, Integer restoredFrom,
        CurrentUser admin) {
        EvalDefinition definition = found.definition();
        if (definition.kind() == DefinitionKind.BUNDLE) {
            checkBundle(definition.bundle(), body, siblings);
        } else {
            checkQuestion(definition.bundle(), definition.question(), body, siblings);
        }
        if (body.hash().equals(definition.currentHash())) {
            return;
        }
        if (!store.revise(definition, body, reason, restoredFrom, admin.id())) {
            throw changed();
        }
    }


    private static DefinitionBody body(String bundle, JsonNode given) {
        if (!given.isObject()) {
            throw new InvalidDefinitionException(bundle + ".json", "", "the body must be an object");
        }
        try {
            return DefinitionBody.of(given);
        } catch (JacksonException ex) {
            // 담지 못하는 크기의 수다
            throw new InvalidDefinitionException(bundle + ".json", "", ex.getOriginalMessage(), ex);
        }
    }


    /** 묶음의 통과 기준은 문항의 검사에도 쓴다. 돌던 문항이 이 글 때문에 건너뛰게 되면 받지 않는다. */
    private void checkBundle(String bundle, DefinitionBody body, List<StoredDefinition> siblings) {
        EvalBundle next = bundles.readBundle(bundle, body);
        Map<String, EvalDefinitionProblem> problems = problems(siblings);
        for (StoredDefinition each : siblings) {
            if (each.definition().kind() == DefinitionKind.QUESTION && !resting(each) && !problems.containsKey(each.definition().question())) {
                try {
                    bundles.readQuestion(next, each.current().body(), null);
                } catch (InvalidDefinitionException ex) {
                    throw new InvalidDefinitionException(bundle + ".json", "pass", "breaks a question of the bundle: " + ex.reason());
                }
            }
        }
    }


    private void checkQuestion(String bundle, String question, DefinitionBody body, List<StoredDefinition> siblings) {
        if (!question.equals(body.node().path("id").asString(""))) {
            throw new InvalidDefinitionException(bundle + ".json", "id", "id must stay " + question);
        }
        List<DefinitionBody> together = Stream.concat(Stream.of(body), siblings.stream()
            .filter(each -> each.definition().kind() == DefinitionKind.QUESTION && !each.definition().question().equals(question))
            .map(each -> each.current().body())).toList();
        bundles.checkQuestion(header(bundle, siblings), body, EvalBundles.duplicateIds(together));
    }


    private EvalBundle header(String bundle, List<StoredDefinition> siblings) {
        DefinitionBody body = siblings.stream().filter(each -> each.definition().kind() == DefinitionKind.BUNDLE).findFirst()
            .orElseThrow(EvalDefinitionEditor::notFound).current().body();
        try {
            return bundles.readBundle(bundle, body);
        } catch (InvalidDefinitionException ex) {
            throw new InvalidDefinitionException(bundle + ".json", "", "the bundle cannot be read: " + ex.reason());
        }
    }


    /** 이 서버의 평가가 건너뛰는 묶음과 문항마다의 까닭이다. 열쇠는 문항의 식별자이고, 문제가 없으면 들지 않는다. */
    private Map<String, EvalDefinitionProblem> problems(List<StoredDefinition> siblings) {
        Map<String, EvalDefinitionProblem> problems = new HashMap<>();
        Set<String> running = new HashSet<>();
        for (StoredDefinition each : siblings) {
            EvalDefinition definition = each.definition();
            DefinitionBody body = each.current().body();
            try {
                if (definition.kind() == DefinitionKind.BUNDLE) {
                    bundles.readBundle(definition.bundle(), body);
                    continue;
                }
                List<EvalQuestion> read = bundles.readQuestion(header(definition.bundle(), siblings), body, null);
                // 평가는 도는 순서대로 읽어 뒤에 온 겹친 문항을 뺀다
                if (!body.flag("resting") && !body.flag("local")) {
                    if (read.stream().anyMatch(question -> running.contains(question.id()))) {
                        throw new InvalidDefinitionException(definition.bundle() + ".json", "id", "duplicate question id after expanding " + definition.question());
                    }
                    read.forEach(question -> running.add(question.id()));
                }
            } catch (InvalidDefinitionException ex) {
                problems.put(definition.question(), new EvalDefinitionProblem(ex.field(), ex.reason()));
            }
        }
        return problems;
    }


    private static EvalDefinitionRow row(StoredDefinition stored, EvalDefinitionProblem problem, Map<Long, String> people) {
        EvalDefinition definition = stored.definition();
        DefinitionVersion current = stored.current();
        boolean bundle = definition.kind() == DefinitionKind.BUNDLE;
        JsonNode body = current.body().node();
        return new EvalDefinitionRow(definition.kind(), definition.bundle(), bundle ? BUNDLE : definition.question(),
            body.path(bundle ? "title" : "tag").asString(""), resting(stored) ? DefinitionState.RESTING : DefinitionState.ACTIVE,
            body.path("local").asBoolean(false), current.version(), current.reason(), name(current, people), current.createdAt(),
            stored.pending() == null ? null : stored.pending().rev(), problem);
    }


    private static boolean resting(StoredDefinition stored) {
        return stored.current().body().node().path("resting").asBoolean(false);
    }


    /** MySQL 은 대소문자를 가리지 않고 찾으므로 이름을 다시 견준다. */
    private static StoredDefinition require(List<StoredDefinition> stored, String bundle, String question) {
        String key = BUNDLE.equals(question) ? "" : question;
        return stored.stream().filter(each -> each.definition().bundle().equals(bundle) && each.definition().question().equals(key)).findFirst()
            .orElseThrow(EvalDefinitionEditor::notFound);
    }


    private Map<Long, String> people(Stream<DefinitionVersion> versions) {
        Set<Long> authors = versions.map(DefinitionVersion::author).filter(Objects::nonNull).collect(Collectors.toSet());
        return names.namesOf(authors);
    }


    private static String name(DefinitionVersion version, Map<Long, String> people) {
        return version.author() == null ? null : people.get(version.author());
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.QUALITY_EVAL_NOT_FOUND, "no such eval definition");
    }


    private static ApiException changed() {
        return new ApiException(ErrorCode.EVAL_DEFINITION_CHANGED, "the evaluation definition was changed by another request");
    }
}

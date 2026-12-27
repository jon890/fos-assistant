package com.bifos.assistant.quality.question.application.service;

import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.question.domain.BundleFile;
import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.bifos.assistant.quality.question.domain.EvalDefinition;
import com.bifos.assistant.quality.question.domain.StoredDefinition;
import com.bifos.assistant.quality.question.domain.type.DefinitionKind;
import com.bifos.assistant.quality.question.domain.type.DefinitionReason;
import com.bifos.assistant.quality.question.infra.BundleFiles;
import com.bifos.assistant.quality.question.infra.repository.EvalDefinitionStore;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * 이미지에 든 묶음 파일의 새 글을 평가 DB 에 반영한다(docs/features/admin/admin-eval-service/design.md 의 「개발 PR 의 문항이 들어가는 길」).
 *
 * <p>새 글인지는 {@code rev} 로만 안다. 앞 이미지로 되돌리면 파일의 {@code rev} 가 낮아 아무것도 바꾸지 않는다. 화면에서 고친 글은 덮지 않고 파일의 글을 기다리게
 * 둔다. 파일에서 사라진 것은 되돌린 것과 구별되지 않아 보지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalDefinitionDeploy {

    private final BundleFiles files;
    private final EvalBundles bundles;
    private final EvalDefinitionStore store;


    /** 평가를 받기 전에 부른다. 틀린 파일이나 문항은 그것만 빼고 로그에 남긴다. 저장하지 못하면 모두 되돌리고 예외를 낸다. */
    public void apply() {
        List<BundleFile> read = read();
        store.inTransaction(() -> {
            // 겹침을 본 뒤에 화면이 같은 묶음을 고치지 못하게 한다. 읽기 전에 잠가야 앞 저장이 보인다
            read.stream().map(BundleFile::key).sorted().forEach(store::lockBundle);
            Map<String, List<StoredDefinition>> stored = store.findStored().stream().collect(Collectors.groupingBy(each -> each.definition().bundle()));
            DefinitionReason added = stored.isEmpty() ? DefinitionReason.SEED : DefinitionReason.DEPLOY;
            read.forEach(file -> apply(file, stored.getOrDefault(file.key(), List.of()), added));
            return null;
        });
    }


    private List<BundleFile> read() {
        List<Resource> found;
        try {
            found = files.list();
        } catch (IllegalStateException ex) {
            log.error("평가 묶음 파일을 찾지 못해 배포한 문항을 반영하지 않는다. 평가 DB 의 문항으로 돈다", ex);
            return List.of();
        }
        return found.stream().map(file -> valid(() -> files.read(file))).flatMap(Optional::stream).toList();
    }


    private void apply(BundleFile file, List<StoredDefinition> stored, DefinitionReason added) {
        Optional<EvalBundle> bundle = valid(() -> bundles.readBundle(file.key(), file.bundle().body()));
        if (bundle.isEmpty()) {
            // 통과 기준을 몰라 문항도 검사할 수 없다
            return;
        }
        file.problems().forEach(EvalDefinitionDeploy::rejected);
        Map<String, StoredDefinition> before = stored.stream().collect(Collectors.toMap(each -> each.definition().question(), Function.identity()));
        EvalBundle fromFile = bundle.get();
        EvalBundle now = now(file, before).orElse(fromFile);
        boolean broken = replaces(before, file.bundle()) && breaks(file, now, fromFile, before);
        boolean applied = !broken && apply(file.key(), file.bundle(), 0, definition(before, ""), added);
        // 화면에서 고쳐 파일의 글을 기다리게 둔 묶음이면 문항은 화면의 글로 돈다
        EvalBundle header = !broken && replaces(before, file.bundle()) ? fromFile : now;
        Set<String> refused = refused(file, header, before);
        for (int index = 0; index < file.questions().size(); index++) {
            BundleFile.Entry entry = file.questions().get(index);
            if (!refused.contains(entry.question())) {
                applied |= apply(file.key(), entry, index, definition(before, entry.question()), added);
            }
        }
        if (applied) {
            order(file);
        }
    }


    /** 파일의 묶음 글이 DB 에 남을 문항을 건너뛰게 만드는가. 화면에서 묶음을 고칠 때와 같은 기준이다. */
    private boolean breaks(BundleFile file, EvalBundle now, EvalBundle fromFile, Map<String, StoredDefinition> before) {
        Set<String> replacing = file.questions().stream().filter(entry -> replaces(before, entry) && readable(fromFile, entry.body()))
            .map(BundleFile.Entry::question).collect(Collectors.toSet());
        Optional<String> broken = before.values().stream()
            .filter(each -> each.definition().kind() == DefinitionKind.QUESTION && !replacing.contains(each.definition().question()))
            .filter(each -> readable(now, each.current().body()) && !each.current().body().flag("resting") && !readable(fromFile, each.current().body()))
            .map(each -> each.definition().question()).findFirst();
        broken.ifPresent(question -> rejected("invalid eval bundle " + file.key() + ".json: breaks question " + question + " of the bundle"));
        return broken.isPresent();
    }


    /** DB 에 있는 묶음의 지금 글이다. 아직 없거나, 앞 이미지라 읽지 못하면 비어 있다. */
    private Optional<EvalBundle> now(BundleFile file, Map<String, StoredDefinition> before) {
        try {
            return Optional.ofNullable(before.get("")).map(stored -> bundles.readBundle(file.key(), stored.current().body()));
        } catch (IllegalStateException ex) {
            return Optional.empty();
        }
    }


    /**
     * 반영하지 않을 문항이다. DB 에 남을 글과 {@code {store}} 를 펼친 id 가 겹치면 DB 에 먼저 있는 글을 두고 파일의 글을 뺀다. 빠진 글 때문에 DB 의 글이 남으면
     * 그 글과도 겹치지 않을 때까지 다시 본다.
     */
    private Set<String> refused(BundleFile file, EvalBundle header, Map<String, StoredDefinition> before) {
        Set<String> refused = new HashSet<>();
        for (BundleFile.Entry entry : file.questions()) {
            EvalDefinition definition = definition(before, entry.question());
            if ((definition == null || entry.rev() > definition.appliedRev()) && !valid(header, entry, Set.of())) {
                refused.add(entry.question());
            }
        }
        int refusedBefore;
        do {
            refusedBefore = refused.size();
            Map<String, DefinitionBody> after = before.values().stream().filter(each -> each.definition().kind() == DefinitionKind.QUESTION)
                .collect(Collectors.toMap(each -> each.definition().question(), each -> each.current().body()));
            List<BundleFile.Entry> replacing = file.questions().stream()
                .filter(entry -> !refused.contains(entry.question()) && replaces(before, entry)).toList();
            replacing.forEach(entry -> after.put(entry.question(), entry.body()));
            Set<String> duplicates = EvalBundles.duplicateIds(List.copyOf(after.values()));
            replacing.stream().filter(entry -> !valid(header, entry, duplicates)).forEach(entry -> refused.add(entry.question()));
        } while (refused.size() > refusedBefore);
        return refused;
    }


    /** 이 파일의 글이 새로 쓰이는가. */
    private static boolean replaces(Map<String, StoredDefinition> before, BundleFile.Entry entry) {
        EvalDefinition definition = definition(before, entry.question());
        return definition == null || definition.replacedBy(entry);
    }


    private static EvalDefinition definition(Map<String, StoredDefinition> before, String question) {
        StoredDefinition found = before.get(question);
        return found == null ? null : found.definition();
    }


    private boolean valid(EvalBundle header, BundleFile.Entry entry, Set<String> duplicates) {
        return valid(() -> {
            bundles.checkQuestion(header, entry.body(), duplicates);
            return entry;
        }).isPresent();
    }


    private boolean readable(EvalBundle header, DefinitionBody body) {
        try {
            bundles.readQuestion(header, body, null);
            return true;
        } catch (IllegalStateException ex) {
            return false;
        }
    }


    /** @return 파일의 글을 반영했으면 참. 이미 반영했거나 기다리게 뒀으면 거짓이다 */
    private boolean apply(String bundle, BundleFile.Entry entry, int position, EvalDefinition definition, DefinitionReason added) {
        if (definition == null) {
            store.insert(bundle, entry, position, added);
            return true;
        }
        String hash = entry.body().hash();
        if (entry.rev() <= definition.appliedRev()) {
            if (entry.rev() == definition.appliedRev() && !hash.equals(definition.appliedHash())) {
                sameRevOtherBody(bundle, entry);
            }
            return false;
        }
        if (hash.equals(definition.currentHash())) {
            store.markApplied(definition.id(), entry);
            return true;
        }
        if (!definition.edited()) {
            store.deploy(definition, entry);
            return true;
        }
        if (entry.rev() > definition.pendingRev()) {
            store.hold(definition.id(), entry);
            log.info("화면에서 고친 평가 문항이라 배포한 글을 기다리게 둔다 bundle={} question={} rev={}", bundle, entry.question(), entry.rev());
        } else if (entry.rev() == definition.pendingRev() && !hash.equals(definition.pendingHash())) {
            sameRevOtherBody(bundle, entry);
        }
        return false;
    }


    private static void sameRevOtherBody(String bundle, BundleFile.Entry entry) {
        log.warn("같은 번호의 다른 글이라 평가 문항을 반영하지 않는다 bundle={} question={} rev={}", bundle, entry.question(), entry.rev());
    }


    /** 파일의 순서대로 두고, 파일에 없는 문항은 지금 순서대로 그 뒤에 둔다. */
    private void order(BundleFile file) {
        List<String> inFile = file.questions().stream().map(BundleFile.Entry::question).toList();
        int after = inFile.size();
        for (EvalDefinition definition : store.findAll(file.key())) {
            if (definition.kind() == DefinitionKind.QUESTION) {
                int index = inFile.indexOf(definition.question());
                int position = index >= 0 ? index : after++;
                if (position != definition.position()) {
                    store.move(definition.id(), position);
                }
            }
        }
    }


    /** 검사에 걸리면 까닭을 로그에 남기고 비운다. 평가 DB 를 쓰는 일은 여기 넣지 않는다. */
    private static <T> Optional<T> valid(Supplier<T> check) {
        try {
            return Optional.of(check.get());
        } catch (IllegalStateException ex) {
            rejected(ex.getMessage());
            return Optional.empty();
        }
    }


    private static void rejected(String reason) {
        log.warn("배포한 평가 문항이 검사에 걸려 반영하지 않는다 reason={}", reason);
    }
}

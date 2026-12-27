package com.bifos.assistant.quality.question.application.service;

import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.expect.application.ExpectItems;
import com.bifos.assistant.quality.question.domain.BundleFile;
import com.bifos.assistant.quality.question.infra.BundleFiles;
import com.bifos.assistant.quality.question.infra.repository.EvalDefinitionStore;
import com.bifos.assistant.quality.screenaction.application.EvalActionChecks;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.EvalTestDatabase;
import java.time.Clock;
import java.util.Set;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;

/** 묶음 파일을 새 평가 DB 에 반영하고 서버처럼 DB 에서 읽는다. 서버는 틀린 문항을 빼고 뜨지만, 저장소의 파일이 틀리면 CI 가 멈추도록 여기서는 예외를 낸다. */
public record DeployedBundles(EvalDefinitionStore store, EvalBundles bundles) {

    private static EvalBundles repository;


    public static DeployedBundles on(EvalDatabase database) {
        EvalDefinitionStore store = new EvalDefinitionStore(database, Clock.systemUTC());
        return new DeployedBundles(store, new EvalBundles(store, new EvalActionChecks(), new ExpectItems()));
    }


    /** 이미지에 드는 묶음 파일이다. 읽기만 하므로 한 번 반영한 것을 함께 쓴다. */
    public static synchronized EvalBundles repository() {
        if (repository == null) {
            repository = load("classpath:quality/bundles/");
        }
        return repository;
    }


    /** @throws IllegalStateException 파일이나 문항 가운데 하나라도 검사에 걸리면 */
    public static EvalBundles load(String location) {
        DeployedBundles deployed = on(EvalTestDatabase.connected());
        BundleFiles files = new BundleFiles(new DefaultResourceLoader(), location);
        for (Resource resource : files.list()) {
            BundleFile file = files.read(resource);
            if (!file.problems().isEmpty()) {
                throw new IllegalStateException(String.join("\n", file.problems()));
            }
            Set<String> duplicates = EvalBundles.duplicateIds(file.questions().stream().map(BundleFile.Entry::body).toList());
            if (!duplicates.isEmpty()) {
                throw new IllegalStateException(file.key() + ".json: duplicate question id " + duplicates);
            }
            EvalBundle bundle = deployed.bundles.readBundle(file.key(), file.bundle().body());
            file.questions().forEach(question -> deployed.bundles.readQuestion(bundle, question.body(), null));
        }
        deployed.deploy(location);
        return deployed.bundles;
    }


    /** 이 폴더의 파일이 든 이미지로 서버를 띄운 것과 같다. */
    public void deploy(String location) {
        new EvalDefinitionDeploy(new BundleFiles(new DefaultResourceLoader(), location), bundles, store).apply();
    }
}

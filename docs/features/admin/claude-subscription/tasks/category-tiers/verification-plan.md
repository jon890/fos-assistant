# Claude 구독 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | v1 모델 설정 JSON 그룹(비운 단계, 칸 정의 없음, provider 를 비운 옛 정의) | `cd backend && ./gradlew test --tests '*ModelSettingJsonTest' --tests '*ModelTierServiceTest' --tests '*ModelTierPersistenceTest'` 로 읽기와 실행 요청 값을 본다 | v1 을 읽은 설정의 칸과 실행 요청 값이 바뀌지 않는다. 새 칸이 없는 저장은 `"version":1` 이다 | 격리된 backend 테스트(H2) | worker | 없음 | PR 전 |
| REQ1 | 선언 조회가 빈 목록이거나 실패, 또는 `installable` 거짓 | `cd backend && ./gradlew test --tests '*GroupModelSettingServiceTest'` | 개인 구독 범주 켜기 저장이 `VALIDATION_FAILED` 이고 저장소가 바뀌지 않는다 | 격리된 backend 테스트 | worker | 없음 | PR 전 |
| REQ1 | 선언은 있지만 개인 구독을 켜지 않은 그룹, 그룹 목록에 `anthropic` 모델 | `cd backend && ./gradlew test --tests '*GroupModelCatalogServiceTest' --tests '*ModelTierPersistenceTest'` | 공용 목록에 `anthropic` 은 남고 선언의 `hermesProvider` 는 빠진다. `anthropic` 모델을 공용 단계로 저장하고 다시 읽으면 같다 | 격리된 backend 테스트 | worker | 없음 | PR 전 |
| REQ1 | 선언 root 와 플러그인 원본 root 를 임시 폴더로 둔 대시보드 plugin | `python3 -m unittest discover -s hermes/tests -p 'test_dashboard_profile_api_model_providers.py'` | 토큰 없이 401, 올바른 선언만 나오고 원본 폴더가 있을 때만 `installable` 참 | 격리된 hermes 테스트 | worker | 없음 | PR 전 |
| REQ1 | 선언 없음 응답(`providersRead` 참, `personal` 빔), 선언을 읽지 못한 응답, `installable` 거짓 응답 | `cd web && pnpm test:browser test/browser/admin-model-tiers.spec.ts` | 선언이 없거나 읽지 못하면 Claude 칸 없이 그 까닭의 안내가 보인다. 설치할 수 없으면 「Hermes 에 Claude 구독 provider 가 없어요」 가 보이고 켜기 칸이 꺼진다 | 응답을 바꿔 끼운 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ16 | v1 설정(첫 칸 `openai-codex`, 첫 칸 provider 비움, 모두 비움) | `cd backend && ./gradlew test --tests '*GroupModelSettingServiceTest'` 와 `cd web && node --test test/unit/shared-category-name.test.ts` | `nameSource` 가 각각 `openai-codex`, null, null 이고 화면 이름이 「ChatGPT 구독」, 「기본 모델」, 「기본 모델」 이다 | 격리된 backend, web 단위 테스트 | worker | 없음 | PR 전 |
| REQ16 | 관리자가 아닌 사용자, 선언에 없는 모델 id | `cd backend && ./gradlew test --tests '*GroupModelSettingServiceTest'` | 각각 `FORBIDDEN`, `VALIDATION_FAILED` 이고 값이 바뀌지 않는다 | 격리된 backend 테스트 | worker | 없음 | PR 전 |
| REQ16 | 선언이 있고 설치할 수 있는 응답 | `cd web && pnpm test:browser test/browser/admin-model-tiers.spec.ts` 의 이름 바꾸기와 Claude 단계표 저장 | 저장 본문의 `sharedName` 이 「OpenAI」, `personal.claude-subscription` 의 Instant 가 `haiku`, Medium 이 `sonnet` 이다 | 응답을 바꿔 끼운 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ1 | v1 설정(새 칸 없음) | `cd backend && ./gradlew test --tests '*ModelSettingJsonTest'` | v1 출력이 지금 코드가 쓰던 key 집합만 담은 고정 문자열과 같다. 옛 이미지가 그 줄을 읽는다 | 격리된 backend 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ16 | 운영 배포 | 배포 뒤 관리자 「모델」 화면에서 지금 단계표가 「ChatGPT 구독」 공용 범주로 같은 값으로 보이는지, Hermes 묶음의 선언이 보이는지 확인한다 | 값이 배포 전과 같고, 선언 원본 폴더가 없으면 설치할 수 없다는 안내가 보인다 | 운영 저장소 절차 | 코디네이터 | 배포 | PR 뒤 |

뒤 PR 로 미루는 인수 조건: REQ16 의 「입력창 범주 목록에 공용 이름이 보인다」 와 REQ1 의 「입력창, 설정, 에이전트 상세에 Claude 가 없다」 는 범주를 사용자 응답에 더하는 PR2 가 검증한다. 공용 단계로 저장한 Anthropic 직접 호출 모델의 실행 요청은 이 PR 이 실행 해석을 바꾸지 않으므로 지금 `ModelTierServiceTest` 의 해석 검사가 지킨다.

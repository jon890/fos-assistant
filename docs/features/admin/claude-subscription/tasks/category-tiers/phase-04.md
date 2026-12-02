# Phase 04. 관리자 「모델」 화면의 공용 범주 이름과 개인 구독 범주 단계표

**Execution profile**: standard

## 목표

관리자 「모델」 화면의 「그룹 모델 설정」 이 지금 단계표를 공용 범주로 보이고 그 이름을 정하게 하며, 선언이 있는 개인 구독 범주를 켜고 단계마다 선언의 모델과 강도를 고르게 한다. 저장 단추 하나로 함께 저장한다.

**범위 외**: 입력창의 범주 고르기, 「AI 구독」 화면(뒤 PR).

## 컨텍스트

**요구사항**: REQ1, REQ16

**근거 문서**: `docs/features/admin/claude-subscription/spec.md` 의 REQ1, REQ16. `docs/features/admin/claude-subscription/design.md` 의 「모델 설정 JSON」, 「보조 호출과 하위 에이전트」 의 공용 실행 표(관리자 화면 줄)

- 화면은 `web/src/components/admin/group-tier-settings.tsx`(311줄)의 `GroupTierSettings` 와 `TierFields` 다. 읽기와 저장은 `web/src/lib/model-tiers.ts` 의 `getGroupModelTiers`, `saveGroupTiers` 다. Next 경로(`web/src/app/api/admin/model-tiers/route.ts`, `web/src/app/api/chat/model-tiers/group/route.ts`)는 본문을 그대로 넘기므로 고치지 않는다.
- 이름 표는 `web/src/lib/provider-label.ts` 의 `providerLabel` 이다.
- phase-03 의 응답 칸: `sharedName`, `nameSource`, `providersRead`, `personal[]`(`id`, `categoryName`, `declared`, `installable`, `enabled`, `tiers`, `models[{id,label,efforts}]`, `tokenReaders`). 저장 본문의 새 칸: `sharedName`(빈 글이면 지움), `personal: {<id>: {enabled, tiers}}`.
- 브라우저 테스트는 `web/test/browser/admin-model-tiers.spec.ts` 의 `stub` 처럼 응답을 바꿔 끼우고 저장 본문만 본다. 화면 문구 규칙은 rule-58 을 본다.

## 의도 메모

- 개인 구독 범주 부분은 새 파일 `web/src/components/admin/personal-category-settings.tsx` 로 뺀다. `group-tier-settings.tsx` 가 길어지지 않게 하고 선언 모델만 고르는 칸이 공용 칸(그룹 목록에서 고름)과 다르기 때문이다.
- 이름 입력 칸은 저장된 이름이 없으면 화면이 만든 이름(`providerLabel(nameSource)`, 없으면 「기본 모델」)을 채워 둔다. 그래서 처음 저장하면 그 이름이 굳는다(설계 「모델 설정 JSON」).
- 선언을 읽지 못했거나(`providersRead` 거짓) 설치할 수 없으면 켜기 칸을 끄고 까닭을 보인다. 끄는 것은 늘 된다.

## 작업 항목

### 1. `web/src/lib/model-tiers.ts` 수정

- 타입 `PersonalCategory`, `DeclaredModel` 과 `GroupModelTiers` 의 새 칸
- `saveGroupTiers(tiers, defaultTier, extra?: {sharedName: string; personal: Record<string, {enabled: boolean; tiers: ModelTier[]}>})` 가 extra 를 본문에 더한다

### 1-1. `web/src/lib/provider-label.ts` 수정

`sharedCategoryName(sharedName, nameSource): string` 순수 함수를 둔다. 저장된 이름이 있으면 그것, 아니면 `providerLabel(nameSource) ?? "기본 모델"`. 이 파일은 `@/` import 가 없어 `node --test` 가 읽는다(rule-59). 이미 `test/unit/provider-label.test.ts` 가 이 파일을 node 로 읽는다.

### 2. `web/src/components/admin/personal-category-settings.tsx` 신규

범주 하나를 그리는 `PersonalCategorySettings`. 「{categoryName} 켜기」 체크 칸, 단계 다섯마다 모델(선언 `models` 에서만, 「비워 두기」 포함)과 강도(고른 모델의 `efforts`) 고르기. `declared` 거짓이면 「Hermes 에 이 provider 선언이 없어요. 끄는 것만 할 수 있어요」, `installable` 거짓이면 「Hermes 에 {categoryName} 구독 provider 가 없어요」 를 보이고 켜기 칸을 끈다(이미 켜진 범주는 끌 수 있다). 켰는데 채운 칸이 없으면 「단계를 하나 이상 골라 주세요」.

### 3. `web/src/components/admin/group-tier-settings.tsx` 수정

`GroupTierSettings` 는 함수 길이 경고(150줄) 바로 아래다. 범주 상태는 `personal-category-settings.tsx` 의 `CategoryDraft` 한 값과 도우미(`categoryDraftOf`, `categoryChanges`, `readsToken`, `categoryDraftIncomplete`), 부품(`SharedNameField`, `PersonalCategoriesSection`)으로 두고, 그룹 기본 단계 칸은 같은 파일의 작은 부품 `GroupDefaultTierField` 로 뺀다.


- 「공용 범주 이름」 입력 칸(`maxLength` 64)을 맨 위에 둔다. 처음 값은 `sharedCategoryName`
- 범주 칸과 상관없이 「개인 구독 범주」 소제목 아래 안내를 둔다. `providersRead` 거짓이면 「Hermes 의 provider 선언을 읽지 못했어요. 지금은 개인 구독 범주를 켤 수 없어요」, 읽었는데 `personal` 이 비었으면 「Hermes 에 개인 구독 provider 선언이 없어요」. 문구에 서비스 이름을 쓰지 않는다(설계 「책임과 경계」). 옛 backend 응답에 새 칸이 없으면 `personal` 은 빈 목록, `providersRead` 는 거짓으로 읽는다
- 공용 단계 칸 옆 안내: 켜진 개인 구독 범주의 `tokenReaders` 에 그 단계의 provider 가 있으면 「토큰을 넣은 사용자의 비공개 에이전트에서는 이 단계가 돌지 않아요」
- 개인 구독 범주마다 `PersonalCategorySettings` 를 그리고, 저장할 때 이름과 범주를 함께 보낸다. 범주 입력이 맞지 않으면 저장 단추를 끈다

### 4. 이 phase 를 검증하는 테스트

- `web/test/unit/shared-category-name.test.ts` 신규: 저장된 이름, `openai-codex` 출처 → 「ChatGPT 구독」, null 출처 → 「기본 모델」
- `web/test/browser/admin-model-tiers.spec.ts` 수정
  - 개인 구독 범주가 없는 응답이면 Claude 칸이 없고 이름 칸에 「ChatGPT 구독」 이 채워져 있다(REQ1, REQ16)
  - 이름을 「OpenAI」 로 바꾸고 저장하면 본문의 `sharedName` 이 「OpenAI」 다
  - 선언이 있고 설치할 수 있으면 Claude 를 켜고 Instant 에 Haiku, Medium 에 Sonnet 을 고른 저장 본문이 `personal.claude-subscription` 에 그 값을 담는다
  - `installable` 거짓이면 「Hermes 에 Claude 구독 provider 가 없어요」 가 보이고 켜기 칸이 꺼져 있다
  - `providersRead` 거짓이면 범주 칸 없이 「선언을 읽지 못했어요」 안내가 보이고, 읽었는데 선언이 없으면 「provider 선언이 없어요」 안내가 보인다
  - 공용 Instant 가 `anthropic` 이고 Claude 가 켜졌으면 그 칸 옆 안내가 보인다

### 5. 기능 문서

`docs/features/admin/claude-subscription/README.md` 의 `상태:` 를 「일부 구현」 으로 바꾸고 「요구」 를 관리자 화면에서 지금 되는 것(공용 범주 이름, Claude 범주 켜기와 단계표, 사용자 화면은 아직 그대로)으로 고친다. `covers:` 줄에 `GroupModelSettingService.java` 를 더한다. 그 뒤 `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다. ADR-20261201 / personal-subscription 의 「아직 구현하지 않았다」 줄을 지금 구현 범위로 고친다.

## 검증

```bash
cd web && node --test test/unit/shared-category-name.test.ts
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:browser test/browser/admin-model-tiers.spec.ts
node --test test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/model-tiers.ts` | 수정 |
| `web/src/lib/provider-label.ts` | 수정 |
| `web/src/components/admin/personal-category-settings.tsx` | 신규 |
| `web/src/components/admin/group-tier-settings.tsx` | 수정 |
| `web/test/unit/shared-category-name.test.ts` | 신규 |
| `web/test/browser/admin-model-tiers.spec.ts` | 수정 |
| `docs/features/admin/claude-subscription/README.md` | 수정 |
| `docs/adr/ADR-20261201-personal-subscription.md` | 수정 |
| `docs/features/admin/README.md` | 수정 |

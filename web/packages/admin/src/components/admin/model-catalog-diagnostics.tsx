import type { GroupModelCatalog } from "../../lib/model-settings.ts";

type Diagnostics = NonNullable<GroupModelCatalog["diagnostics"]>;
type ExcludedModel = Diagnostics["excludedModels"][number];

/** 실제로 목록에서 빠진 이유만 표시한다. */
export function exclusionText(
  item: ExcludedModel,
  profileCount: number,
): string {
  if (item.reason === "HIDDEN") return "관리자가 숨긴 모델";
  if (item.reason === "PERSONAL_CATEGORY")
    return "개인 구독 범주에서 고르는 모델";
  if (item.reason === "NOT_IN_ALL_PROFILES")
    return `일부 profile 목록에만 있음 (${item.offeringProfiles}/${profileCount})`;
  return "제외 이유를 확인하지 못했어요";
}

/** 숨김 전체나 개별 profile을 노출하지 않고 관리자에게 목록에서 빠진 이유를 알린다. */
export function ModelCatalogDiagnostics({
  diagnostics,
}: {
  diagnostics: Diagnostics | null | undefined;
}) {
  if (!diagnostics) return null;
  return (
    <details
      className="grid gap-2 rounded-md border border-border p-3 text-sm"
      data-testid="model-catalog-diagnostics"
    >
      <summary className="touch-area cursor-pointer font-medium">
        모델 목록 상태와 제외 이유
      </summary>
      <div className="mt-2 grid gap-2 text-muted-foreground">
        <p>
          켜진 profile {diagnostics.profileCount}개 · 일반 조회 응답(캐시 포함){" "}
          {diagnostics.cacheReadProfiles}개 · 새로 읽기 응답{" "}
          {diagnostics.refreshReplyProfiles}개 · 조회 실패 후 이전 목록{" "}
          {diagnostics.staleProfiles}개
        </p>
        <p>
          이 화면이 받은 목록의 상태예요. 제공자가 반환한 실제 목록과 대체
          목록은 Hermes 응답에서 구별할 수 없어요. 새로 읽기 응답이 와도
          계정에서 해당 모델을 지원하는지는 단정할 수 없어요.
        </p>
        <p>
          전체 모델 설정에서는 모든 profile 목록에 있는 모델만 고를 수 있어요.
          모델 숨김은 어느 한 profile에 있는 모델도 보여요.
        </p>
        {diagnostics.excludedModels.length > 0 ? (
          <ul className="grid gap-1" aria-label="공용 모델에서 제외된 모델">
            {diagnostics.excludedModels.map((item) => (
              <li key={JSON.stringify([item.provider, item.model])}>
                <span className="break-all text-foreground">
                  {item.provider} · {item.model}
                </span>
                {" · "}
                <span>{exclusionText(item, diagnostics.profileCount)}</span>
              </li>
            ))}
          </ul>
        ) : null}
        {diagnostics.unauthenticatedProviders.length > 0 ? (
          <details>
            <summary className="cursor-pointer">
              인증 안 됨으로 표시된 제공자
            </summary>
            <ul className="grid gap-1">
              {diagnostics.unauthenticatedProviders.map((item) => (
                <li key={item.provider}>
                  {item.provider} · {item.profileCount}/
                  {diagnostics.profileCount}개
                </li>
              ))}
            </ul>
            <p>
              Hermes 가 인증 안 됨으로 답한 수이며 계정의 모델별 권한은 확인하지
              못했어요.
            </p>
          </details>
        ) : null}
      </div>
    </details>
  );
}

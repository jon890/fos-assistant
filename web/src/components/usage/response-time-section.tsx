"use client";

import { useRef, useState } from "react";
import type { components } from "@/lib/contracts/generated/control-plane";
import { Button } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { NativeSelect } from "@/components/ui/native-select";
import { Notice } from "@/components/ui/notice";
import { fetchResponseTimes } from "@/lib/usage-api";
import { ResponseTimeBundles } from "./response-time-bundles";

export type ResponseTimeView = components["schemas"]["ResponseTimeView"];

type Kind = components["schemas"]["ResponseTimeKind"];

type KindView = components["schemas"]["ResponseTimeKindView"];

/** 일의 종류를 화면에서 부르는 말이다. 스펙 REQ2 의 이름을 따른다. */
const KIND_LABELS: Record<Kind, string> = {
  DELEGATED: "맡긴 큰 작업",
  BROWSER: "브라우저 일",
  TOOL: "도구를 쓰는 답",
  CHAT: "짧은 대화",
};

const ALL_TIERS = "";

/** 더 읽은 앞 묶음을 붙인다. 이미 있는 묶음 번호는 한 번만 보인다. */
function appendKind(current: KindView, next: KindView): KindView {
  const known = new Set(current.bundles.map((bundle) => bundle.number));
  return {
    ...current,
    awaitingResults: next.awaitingResults,
    bundles: [
      ...current.bundles,
      ...next.bundles.filter((bundle) => !known.has(bundle.number)),
    ],
    nextBefore: next.nextBefore,
  };
}

/**
 * 관리자 사용량 화면의 응답 시간 탭이다. 종류마다 20건 묶음을 최근 것부터 보인다.
 *
 * 단계 선택과 종류별 커서(`nextBefore`)를 따로 갖는다. 단계를 바꾸면 네 종류를 다시 읽어
 * 모든 커서가 처음으로 돌아간다. 단계를 바꾸는 사이 늦게 온 더 보기 응답은 조회 세대로 버린다.
 */
export function ResponseTimeSection({
  initial,
}: {
  initial: ResponseTimeView;
}) {
  const [view, setView] = useState(initial);
  const [changing, setChanging] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const [loadingKinds, setLoadingKinds] = useState<ReadonlySet<Kind>>(
    () => new Set(),
  );
  const [moreFailures, setMoreFailures] = useState<
    Partial<Record<Kind, string>>
  >({});
  const generation = useRef(0);
  const loadingRef = useRef(new Set<Kind>());

  async function changeTier(value: string) {
    const tier = value === ALL_TIERS ? null : value;
    const asked = ++generation.current;
    loadingRef.current.clear();
    setLoadingKinds(new Set());
    setMoreFailures({});
    setChanging(true);
    setFailure(null);
    try {
      const response = await fetchResponseTimes({ tier });
      if (asked !== generation.current) return;
      if (!response.ok) {
        setFailure("응답 시간을 불러오지 못했어요.");
        return;
      }
      const next = (await response.json()) as ResponseTimeView;
      // 본문을 읽는 사이 단계를 또 바꿨으면 이 응답은 버린다.
      if (asked !== generation.current) return;
      setView(next);
    } catch {
      if (asked === generation.current)
        setFailure("응답 시간을 불러오지 못했어요.");
    } finally {
      if (asked === generation.current) setChanging(false);
    }
  }

  async function loadMore(kind: KindView) {
    const before = kind.nextBefore;
    if (before === null || loadingRef.current.has(kind.kind)) return;
    const asked = generation.current;
    loadingRef.current.add(kind.kind);
    setLoadingKinds(new Set(loadingRef.current));
    setMoreFailures((current) => ({ ...current, [kind.kind]: undefined }));
    let failed = false;
    try {
      const response = await fetchResponseTimes({
        tier: view.tier,
        kind: kind.kind,
        before,
      });
      if (asked !== generation.current) return;
      const next = response.ok
        ? ((await response.json()) as ResponseTimeView).kinds.find(
            (each) => each.kind === kind.kind,
          )
        : undefined;
      if (asked !== generation.current) return;
      if (next === undefined) {
        failed = true;
        return;
      }
      setView((current) => ({
        ...current,
        kinds: current.kinds.map((each) =>
          each.kind === next.kind ? appendKind(each, next) : each,
        ),
      }));
    } catch {
      failed = asked === generation.current;
    } finally {
      if (asked === generation.current) {
        loadingRef.current.delete(kind.kind);
        setLoadingKinds(new Set(loadingRef.current));
        if (failed)
          setMoreFailures((current) => ({
            ...current,
            [kind.kind]:
              "앞 묶음을 더 읽지 못했어요. 잠시 뒤 다시 시도해 주세요.",
          }));
      }
    }
  }

  return (
    <section aria-label="응답 시간" className="space-y-8">
      <div className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <p className="max-w-2xl text-sm leading-6 text-muted-foreground">
            내가 보낸 질문을 일의 종류마다 20건씩 묶어 최근 묶음부터 보여요. 첫
            표시는 비서가 처음 무언가를 띄운 때까지예요.
          </p>
          <label className="flex items-center gap-2 text-sm">
            <span className="shrink-0 text-muted-foreground">모델 단계</span>
            <NativeSelect
              className="w-auto"
              data-testid="response-time-tier"
              disabled={changing}
              onChange={(event) => changeTier(event.target.value)}
              value={view.tier ?? ALL_TIERS}
            >
              <option value={ALL_TIERS}>모든 단계</option>
              {view.tiers.map((tier) => (
                <option key={tier.tier} value={tier.tier}>
                  {tier.label}
                </option>
              ))}
            </NativeSelect>
          </label>
        </div>
        {failure ? (
          <Notice variant="error" role="alert">
            {failure}
          </Notice>
        ) : null}
      </div>
      {view.kinds.map((kind) => (
        <KindSection
          key={kind.kind}
          kind={kind}
          loading={loadingKinds.has(kind.kind)}
          disabled={changing}
          failure={moreFailures[kind.kind] ?? null}
          onMore={() => loadMore(kind)}
        />
      ))}
    </section>
  );
}

/** 한 종류의 묶음과 그 종류의 더 보기다. 커서는 부모가 종류마다 갖는다. */
function KindSection({
  kind,
  loading,
  disabled,
  failure,
  onMore,
}: {
  kind: KindView;
  loading: boolean;
  disabled: boolean;
  failure: string | null;
  onMore: () => void;
}) {
  return (
    <section
      aria-label={KIND_LABELS[kind.kind]}
      data-testid="response-time-kind"
      data-kind={kind.kind}
      className="space-y-3"
    >
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h3 className="text-base font-semibold">{KIND_LABELS[kind.kind]}</h3>
        {kind.awaitingResults > 0 ? (
          <span className="text-sm text-muted-foreground">
            결과 대기 {kind.awaitingResults}건
          </span>
        ) : null}
      </div>
      {kind.bundles.length === 0 ? (
        <EmptyState
          title="아직 실행이 없어요"
          description="이 종류의 질문이 끝나면 묶음이 쌓여요."
        />
      ) : (
        <ResponseTimeBundles bundles={kind.bundles} />
      )}
      {failure ? (
        <Notice variant="error" role="alert">
          {failure}
        </Notice>
      ) : null}
      {kind.nextBefore !== null ? (
        <Button
          loading={loading}
          loadingText="불러오는 중…"
          disabled={disabled}
          onClick={onMore}
        >
          더 보기
        </Button>
      ) : null}
    </section>
  );
}

import { BreakdownSection } from "@/components/usage/breakdown-section";
import { PagedExecutionList } from "@/components/usage/paged-execution-list";
import { AttentionMetricsSection } from "@/components/usage/attention-metrics-section";
import { FingerprintSection } from "@/components/usage/fingerprint-section";
import { EvalResponseTimeSection } from "@/components/usage/eval-response-time-section";
import { MonthlySummary } from "@/components/usage/monthly-summary";
import { ResponseTimeSection } from "@/components/usage/response-time-section";
import { SkillUsageList } from "@/components/usage/skill-usage-list";
import { parseUsageTab, UsageTabs } from "@/components/usage/usage-tabs";
import { callContract } from "@/lib/control-plane";

/** 관리자 사용량 화면이다. `basePath` 는 탭 링크의 바탕 경로다. */
export async function UsageScreen({
  basePath,
  searchParams,
}: {
  basePath: string;
  searchParams: Promise<{ tab?: string | string[] }>;
}) {
  const tab = parseUsageTab((await searchParams).tab);
  // 스킬 탭일 때만 호출 이력을, 응답 시간 탭일 때만 묶음과 평가 묶음 목록을 더 읽는다. 다른 탭은 이 조회를 하지 않는다.
  const [
    executionsResult,
    monthlyResult,
    breakdownResult,
    fingerprintResult,
    attentionResult,
    skillsResult,
    responseTimesResult,
    evalBundlesResult,
  ] = await Promise.all([
    callContract("get", "/api/v1/usage/executions/page", {
      query: { limit: 50 },
    }),
    callContract("get", "/api/v1/usage/monthly-cost"),
    callContract("get", "/api/v1/usage/breakdown", {
      query: { axis: "agent" },
    }),
    callContract("get", "/api/v1/usage/breakdown", {
      query: { axis: "fingerprint" },
    }),
    tab === "summary"
      ? callContract("get", "/api/v1/admin/attention/metrics", {
          query: { days: 30 },
        })
      : null,
    tab === "skills" ? callContract("get", "/api/v1/usage/skills") : null,
    tab === "response-times"
      ? callContract("get", "/api/v1/admin/usage/response-times")
      : null,
    tab === "response-times"
      ? callContract("get", "/api/v1/admin/quality/eval-bundles")
      : null,
  ]);
  if (!executionsResult.ok) {
    return <p className="text-sm">{executionsResult.message}</p>;
  }

  const executionPage = executionsResult.data;
  const monthly = monthlyResult.ok ? monthlyResult.data : null;
  const fingerprints = fingerprintResult.ok ? fingerprintResult.data : null;
  // 평가 비교는 첫 묶음만 함께 읽는다. 다른 묶음은 화면에서 고를 때 읽는다.
  const firstEvalBundle = evalBundlesResult?.ok
    ? evalBundlesResult.data[0]
    : undefined;
  const firstEvalRows = firstEvalBundle
    ? await callContract(
        "get",
        "/api/v1/admin/quality/eval-bundles/{bundleId}/response-times",
        { params: { bundleId: firstEvalBundle.id } },
      )
    : null;
  return (
    <div className="mx-auto w-full max-w-5xl">
      <h1 className="mb-2 text-xl font-semibold">사용량과 비용</h1>
      <p className="mb-6 max-w-2xl text-sm leading-6 text-muted-foreground">
        구독 경로로 실행한 항목은 추가 사용 요금이 없어요. 같은 사용량을 API
        가격으로 계산한 금액도 보여 드려요.
      </p>
      <UsageTabs current={tab} basePath={basePath} />
      {tab === "summary" ? (
        <>
          {monthly ? <MonthlySummary monthly={monthly} /> : null}
          {breakdownResult.ok ? (
            <BreakdownSection initial={breakdownResult.data} />
          ) : (
            <p className="mb-8 text-sm">{breakdownResult.message}</p>
          )}
          {attentionResult ? (
            attentionResult.ok ? (
              <AttentionMetricsSection metrics={attentionResult.data} />
            ) : (
              <p className="mb-8 text-sm">{attentionResult.message}</p>
            )
          ) : null}
        </>
      ) : null}
      {tab === "executions" ? (
        <PagedExecutionList
          key={JSON.stringify(executionPage)}
          initialPage={executionPage}
        />
      ) : null}
      {tab === "skills" && skillsResult ? (
        skillsResult.ok ? (
          <SkillUsageList rows={skillsResult.data} />
        ) : (
          <p className="text-sm">{skillsResult.message}</p>
        )
      ) : null}
      {tab === "response-times" && responseTimesResult ? (
        <div className="mb-8 space-y-8">
          {responseTimesResult.ok ? (
            <ResponseTimeSection initial={responseTimesResult.data} />
          ) : (
            <p className="text-sm">{responseTimesResult.message}</p>
          )}
          {evalBundlesResult?.ok ? (
            <EvalResponseTimeSection
              bundles={evalBundlesResult.data}
              initialRows={firstEvalRows?.ok ? firstEvalRows.data : null}
            />
          ) : evalBundlesResult ? (
            <p className="text-sm">{evalBundlesResult.message}</p>
          ) : null}
        </div>
      ) : null}
      {tab === "fingerprints" && fingerprints ? (
        <FingerprintSection
          currency={fingerprints.currency}
          rows={fingerprints.rows}
        />
      ) : null}
    </div>
  );
}

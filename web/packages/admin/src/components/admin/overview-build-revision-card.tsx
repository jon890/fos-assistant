"use client";

import { Button } from "@fos/shared/components/ui/button.tsx";
import {
  Card,
  CardContent,
  CardHeader,
  CardTitle,
} from "@fos/shared/components/ui/card.tsx";
import {
  readBuildRevision,
  type BuildRevisionView,
} from "../../lib/build-revision-api.ts";
import { useOverviewRead } from "./use-overview-read";

/** 이번 조회에 응답한 두 빌드만 비교한다. 전체 배포 완료 여부는 판단하지 않는다. */
function revisionStatus(view: BuildRevisionView): string {
  if (view.backendLookup === "FAILED") return "백엔드 조회 실패";
  if (view.webSourceCommit === null || view.backendSourceCommit === null)
    return "커밋을 비교할 수 없어요";
  return view.webSourceCommit === view.backendSourceCommit
    ? "같은 소스 커밋"
    : "서로 다른 소스 커밋";
}

export function OverviewBuildRevisionCard() {
  const [read, refresh] = useOverviewRead(readBuildRevision);
  return (
    <Card aria-label="응답한 빌드" role="region">
      <CardHeader>
        <CardTitle className="flex items-center justify-between gap-3">
          <h2 className="text-base font-semibold">응답한 빌드</h2>
          <Button
            variant="outline"
            size="sm"
            disabled={read.state === "loading"}
            onClick={refresh}
          >
            다시 읽기
          </Button>
        </CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-3 text-sm">
        <p className="text-muted-foreground">
          이번 조회에 응답한 웹과 백엔드의 소스 커밋이에요. 전체 배포 상태는
          아니에요.
        </p>
        {read.state === "loading" ? (
          <p role="status" aria-busy="true">
            빌드 정보를 확인하는 중이에요
          </p>
        ) : read.state === "failed" ? (
          <p role="alert">빌드 정보를 확인하지 못했어요.</p>
        ) : (
          <>
            <p role="status" className="font-medium">
              {revisionStatus(read.value)}
            </p>
            <dl className="grid gap-2 sm:grid-cols-[auto_1fr]">
              <dt className="text-muted-foreground">웹</dt>
              <dd className="min-w-0 wrap-anywhere font-mono">
                {read.value.webSourceCommit ?? "빌드 기록 없음"}
              </dd>
              <dt className="text-muted-foreground">백엔드</dt>
              <dd className="min-w-0 wrap-anywhere font-mono">
                {read.value.backendLookup === "FAILED"
                  ? "조회하지 못했어요"
                  : (read.value.backendSourceCommit ?? "빌드 기록 없음")}
              </dd>
            </dl>
          </>
        )}
      </CardContent>
    </Card>
  );
}

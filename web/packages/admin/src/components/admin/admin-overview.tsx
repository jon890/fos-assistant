import Link from "next/link";
import { OverviewFailuresCard } from "./overview-failures-card";
import { OverviewMonthlyCard } from "./overview-monthly-card";

/**
 * 관리자 영역의 첫 화면이다. 그룹 전체의 실패와 이번 달 사용량을 카드 둘로 보이고, 아래에서 「개발 문서」 를 연다.
 *
 * <p>카드는 따로 읽어 한쪽이 실패해도 다른 쪽은 그대로 보인다. 요구와 결정은 `docs/features/admin/admin-area/spec.md` 가 갖는다.
 */
export function AdminOverview() {
  return (
    <div className="mx-auto w-full max-w-4xl">
      <h1 className="text-xl font-semibold">요약</h1>
      <p className="mt-1 mb-4 text-sm text-muted-foreground">
        그룹 전체의 실패와 이번 달 사용량을 한눈에 봐요
      </p>
      <div className="grid gap-4 md:grid-cols-2">
        <OverviewFailuresCard />
        <OverviewMonthlyCard />
      </div>
      {/* 문서 화면은 요청마다 문서 폴더를 읽어 미리 받지 않는다. */}
      <Link
        href="/dev-docs"
        prefetch={false}
        className="touch-area mt-4 inline-block text-sm text-muted-foreground underline underline-offset-4 hover:text-foreground"
      >
        개발 문서
      </Link>
    </div>
  );
}

import {
  sharedInstructionRoute,
  type SectionRouteContext,
} from "@/app/api/admin/shared-instructions/route-helper";

/** 관리자. 본문 `{action, revision}` 으로 기본값 바뀜을 처리한다. `action` 은 `ADOPT` 나 `KEEP` 이다. */
export async function POST(request: Request, context: SectionRouteContext) {
  return sharedInstructionRoute(request, context, "/default-change");
}

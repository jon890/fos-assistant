import {
  sharedInstructionRoute,
  type SectionRouteContext,
} from "@/app/api/admin/shared-instructions/route-helper";

/** 관리자. 본문 `{toRevision, revision}` 으로 이력의 버전이나(`toRevision` 이 null 이면) 기본값으로 되돌린다. */
export async function POST(request: Request, context: SectionRouteContext) {
  return sharedInstructionRoute(request, context, "/restore");
}

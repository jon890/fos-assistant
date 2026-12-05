import {
  sharedInstructionRoute,
  type SectionRouteContext,
} from "@/app/api/admin/shared-instructions/route-helper";

/** 관리자. 절 하나와 이력이다. */
export async function GET(request: Request, context: SectionRouteContext) {
  return sharedInstructionRoute(request, context, "");
}

/** 관리자. 본문 `{body, revision}` 으로 저장한다. 그 사이 다른 저장이 있었으면 409 다. */
export async function PUT(request: Request, context: SectionRouteContext) {
  return sharedInstructionRoute(request, context, "");
}

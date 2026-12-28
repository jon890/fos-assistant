import {
  instructionRoute,
  type InstructionRouteContext,
} from "@/app/api/admin/instructions/route-helper";

export async function POST(request: Request, context: InstructionRouteContext) {
  return instructionRoute(request, context, "restore");
}

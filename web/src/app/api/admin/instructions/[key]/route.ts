import {
  instructionRoute,
  type InstructionRouteContext,
} from "@/app/api/admin/instructions/route-helper";

export async function GET(request: Request, context: InstructionRouteContext) {
  return instructionRoute(request, context, "read");
}

export async function PUT(request: Request, context: InstructionRouteContext) {
  return instructionRoute(request, context, "save");
}

import { NextResponse } from "next/server";
import { callContract } from "@/lib/control-plane";
import { isConversationId } from "@/lib/conversation-id";
import { errorResponse } from "@/lib/api-response";

type RouteContext = { params: Promise<{ conversationId: string }> };

async function idOf(context: RouteContext): Promise<string | null> {
  const { conversationId } = await context.params;
  return isConversationId(conversationId) ? conversationId : null;
}

function invalid() {
  return errorResponse(
    "VALIDATION_FAILED",
    "대화 주소가 올바르지 않아요.",
    400,
  );
}

function response(
  result:
    | Awaited<
        ReturnType<
          typeof callContract<
            "/api/v1/chat/conversations/{conversationId}",
            "get"
          >
        >
      >
    | Awaited<
        ReturnType<
          typeof callContract<
            "/api/v1/chat/conversations/{conversationId}",
            "delete"
          >
        >
      >,
) {
  if (!result.ok)
    return errorResponse(result.code, result.message, result.status);
  return result.data === null
    ? new NextResponse(null, { status: result.status })
    : NextResponse.json(result.data);
}

export async function GET(_request: Request, context: RouteContext) {
  const id = await idOf(context);
  return id === null
    ? invalid()
    : response(
        await callContract(
          "get",
          "/api/v1/chat/conversations/{conversationId}",
          {
            params: { conversationId: id },
          },
        ),
      );
}

export async function DELETE(_request: Request, context: RouteContext) {
  const id = await idOf(context);
  return id === null
    ? invalid()
    : response(
        await callContract(
          "delete",
          "/api/v1/chat/conversations/{conversationId}",
          { params: { conversationId: id } },
        ),
      );
}

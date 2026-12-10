"use client";

import { useId, useState } from "react";
import { ClipboardPaste } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { textInputs, type ScreenInput } from "./screen-input";

/**
 * 「휴대폰에서 붙여넣기」 단추와, 클립보드를 읽지 못할 때 여는 붙여 넣을 칸이다(single-chat-ui spec REQ10, DECISION30).
 *
 * <p>글은 키보드와 같은 글자 입력 길(`textInputs` 로 나눈 `text` 입력)로만 보낸다. 그 길이 로그와 오류 응답에 글을 남기지 않는다. 읽은 글은 상태에
 * 남기지 않고, 칸의 글은 보낸 뒤 비운다. 칸은 화면 안에 그린다. 전체 화면에서 열어도 보이게 하려는 것이다.
 */
export function ScreenPaste({
  send,
  off,
  icon = false,
}: {
  send: (input: ScreenInput) => void;
  /** 화면이 닫혔거나 에이전트가 쥔 탭이면 단추와 칸을 끈다 */
  off: boolean;
  /** 넘겨받은 화면의 얇은 줄처럼 글 대신 작은 그림 단추로 그린다. 붙여 넣을 칸은 같다 */
  icon?: boolean;
}) {
  const [manual, setManual] = useState(false);
  const [text, setText] = useState("");
  const fieldId = useId();

  function put(value: string) {
    textInputs(value).forEach(send);
  }

  async function paste() {
    try {
      const read = await navigator.clipboard?.readText?.();
      if (read) return put(read);
    } catch {
      // 권한을 거절했거나 브라우저가 읽기를 막았다. 붙여 넣을 칸으로 받는다.
    }
    setManual(true);
  }

  return (
    <>
      {icon ? (
        <Button
          variant="outline"
          size="icon"
          aria-label="휴대폰에서 붙여넣기"
          disabled={off}
          onClick={() => void paste()}
        >
          <ClipboardPaste aria-hidden />
        </Button>
      ) : (
        <Button
          variant="outline"
          size="sm"
          disabled={off}
          onClick={() => void paste()}
        >
          휴대폰에서 붙여넣기
        </Button>
      )}
      {manual ? (
        <form
          className="flex w-full flex-col gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            if (!text || off) return;
            put(text);
            setText("");
            setManual(false);
          }}
        >
          <label htmlFor={fieldId} className="text-sm text-muted-foreground">
            붙여넣을 글
          </label>
          <Textarea
            id={fieldId}
            rows={2}
            autoCapitalize="off"
            autoComplete="off"
            autoCorrect="off"
            spellCheck={false}
            value={text}
            disabled={off}
            onChange={(event) => setText(event.target.value)}
          />
          <div className="flex gap-2">
            <Button type="submit" size="sm" disabled={off || !text}>
              넣기
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              onClick={() => {
                setText("");
                setManual(false);
              }}
            >
              취소
            </Button>
          </div>
        </form>
      ) : null}
    </>
  );
}

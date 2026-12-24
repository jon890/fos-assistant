"""실측에 쓰는 Claude Code stream-json 대역이다."""

import json
import os
import sys
import time
from pathlib import Path


# 고정한 재설정 시각이다. 2100-01-01T00:00:00Z 다.
RESETS_AT = 4102444800
NATIVE_ERRORS = {
    "rate_limit": "You've hit your session limit",
    "billing_error": "Your credit balance is too low",
    "authentication_failed": "Invalid API key",
    "overloaded": "Overloaded",
    "model_not_found": "There's an issue with the selected model (claude-sonnet-9-9). It may not exist or you may not have "
                       "access to it.",
    "model_unsupported": "API Error: 400 Claude Code 2.1.352 does not support this model; version 2.1.354 or later is required.",
}


def emit(value):
    print(json.dumps(value), flush=True)


def main():
    login = Path(os.environ["CLAUDE_CONFIG_DIR"])
    scenario = (login / "scenario").read_text().strip()
    for line in sys.stdin:
        frame = json.loads(line)
        if frame["type"] == "control_request":
            assert frame["request"]["subtype"] == "get_usage", frame
            limits = {"extra_usage": {"is_enabled": True},
                      "limits": [{"kind": "weekly_all", "percent": 94}]}
            emit({"type": "control_response", "response": {
                "request_id": frame["request_id"], "subtype": "success",
                "response": {"rate_limits_available": True,
                             "rate_limits": None if scenario == "unknown" else limits},
            }})
            return
        if frame.get("shouldQuery") is False:
            emit({"type": "result", "num_turns": 0})
            continue
        with (login / "turns.jsonl").open("a") as log:
            log.write(json.dumps(frame["message"]) + "\n")
    if scenario == "slow":  # 도는 대화 중에 플러그인을 바꾸는 상황이다
        time.sleep(12)
    if scenario == "reserve":
        emit({"type": "rate_limit_event", "rate_limit_info": {
            "rateLimitType": "seven_day", "overageStatus": "allowed", "resetsAt": RESETS_AT,
            "unifiedWindows": {"seven_day": {"utilization": 0.96, "resets_at": RESETS_AT}},
        }})
    if scenario in NATIVE_ERRORS:
        # Claude Code 가 한도, 결제, 인증, 과부하, 모델 거절을 대화 요청 뒤에 알리는 모양이다. 없는 모델의 실제 글은 이와 다르고
        # 단위 테스트가 실측한 글로 본다.
        emit({"type": "assistant", "error": scenario, "message": {
            "content": [{"type": "text", "text": NATIVE_ERRORS[scenario]}]}})
        emit({"type": "result", "subtype": "success", "is_error": True, "num_turns": 1})
        return
    emit({"type": "assistant", "message": {
        "content": [{"type": "text", "text": "fixture reply"}], "stop_reason": "end_turn",
    }})
    emit({"type": "stream_event", "event": {"type": "message_stop"}})
    emit({"type": "result", "subtype": "success", "num_turns": 1,
          "usage": {"input_tokens": 10, "output_tokens": 3}})


if sys.argv[1:] == ["--version"]:
    print("2.1.355 (Claude Code)")
else:
    main()

"""실측에 쓰는 Claude Code stream-json 대역이다."""

import json
import os
import sys
from pathlib import Path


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
    if scenario == "reserve":
        emit({"type": "rate_limit_event", "rate_limit_info": {
            "rateLimitType": "seven_day", "overageStatus": "allowed",
            "unifiedWindows": {"seven_day": {"utilization": 0.96}},
        }})
    emit({"type": "assistant", "message": {
        "content": [{"type": "text", "text": "fixture reply"}], "stop_reason": "end_turn",
    }})
    emit({"type": "stream_event", "event": {"type": "message_stop"}})
    emit({"type": "result", "subtype": "success", "num_turns": 1,
          "usage": {"input_tokens": 10, "output_tokens": 3}})


if sys.argv[1:] == ["--version"]:
    print("2.1.319 (Claude Code)")
else:
    main()

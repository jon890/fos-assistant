// iPhone 미러링 창에 CGEvent 를 직접 보낸다. mirror.ts 가 컴파일해 부르므로 직접 실행하지 않는다.
//
// 사용법: mirror tap <x> <y>
//         mirror swipe <x1> <y1> <x2> <y2> <ms>
//         mirror flick <x1> <y1> <x2> <y2>
//         mirror wheel <x> <y> <px> <횟수>
//         mirror trackpad <x> <y> <dy> [<걸음 수>]
//         mirror key <keycode> [cmd|1]
//         mirror window
//         mirror diff <이미지1> <이미지2>
// 좌표는 미러링 창 왼쪽 위 기준의 point 다. scale 1 캡처의 픽셀 좌표와 같다.
//
// orca computer click 은 누르는 시간이 길어 아이폰이 길게 누르기로 받는다. 그래서 tap 은 40ms 만 누른다.
// wheel 은 픽셀 단위 연속 휠을 phase(시작, 계속, 끝)와 함께 보낸다. 음수 px 면 화면이 아래 내용으로 넘어간다.
// trackpad 는 트랙패드 두 손가락 쓸기를 흉내 낸다. 스크롤 이벤트마다 제스처 이벤트(type 29, 종류 6 = scroll)를 앞세우고
//   phase(대기 128, 시작 1, 계속 2, 뗌 4)를 맞춰 session tap 으로 보낸다. dy 가 양수면 위쪽(예전) 내용이 나온다.
//   이벤트 간격은 30ms 다. Pickle 기본 채팅에서 8~12ms 간격은 움직이지 않거나 되다 말았고, 16ms 는 대체로, 30ms 는 되풀이해 움직였다.
//   30ms 에서는 제스처 이벤트나 tap 종류와 상관없이 움직였다(2026-12-07 실측). 움직인 거리는 매번 달라 dy 와 같지 않다.
//   앱 pid 로 보내면(postToPid) 맥의 데스크톱 공간이 넘어갔다. 그래서 session tap 만 쓴다.
// 창을 찾지 못하면 아무 입력도 보내지 않고 종료 코드 2 로 끝난다. 엉뚱한 자리를 누르지 않기 위해서다.
// diff 는 두 캡처를 같은 크기의 흑백으로 줄여 위아래 10% 를 뺀 픽셀의 평균 차이(0~255)를 출력한다.
// 위는 상태 막대 시계, 아래는 탭 막대라 화면 내용과 상관없이 바뀌거나 늘 같다. 미러링 창이 없어도 돈다.
import ImageIO
import Cocoa

let bundleId = "com.apple.ScreenContinuity"
let a = CommandLine.arguments

func fail(_ message: String, _ code: Int32 = 2) -> Never {
  FileHandle.standardError.write((message + "\n").data(using: .utf8)!)
  exit(code)
}

/** 미러링 앱 프로세스가 가진 화면 위 창 가운데 가장 큰 창의 자리를 돌려준다. */
func mirrorWindow() -> CGRect? {
  guard let app = NSRunningApplication.runningApplications(withBundleIdentifier: bundleId).first else { return nil }
  let list = CGWindowListCopyWindowInfo([.optionOnScreenOnly], kCGNullWindowID) as? [[String: Any]] ?? []
  var best: CGRect?
  for w in list where (w[kCGWindowOwnerPID as String] as? Int32) == app.processIdentifier {
    guard let b = w[kCGWindowBounds as String] as? [String: CGFloat] else { continue }
    let r = CGRect(x: b["X"] ?? 0, y: b["Y"] ?? 0, width: b["Width"] ?? 0, height: b["Height"] ?? 0)
    if r.width > 200 && r.width * r.height > (best.map { $0.width * $0.height } ?? 0) { best = r }
  }
  return best
}

func num(_ i: Int) -> Double {
  guard a.count > i, let v = Double(a[i]) else { fail("숫자 인자가 빠졌거나 틀렸다: \(a.count > i ? a[i] : "(없음)")") }
  return v
}

guard a.count >= 2 else { fail("사용법: mirror tap|swipe|flick|wheel|trackpad|key|window|diff ...") }

/** 이미지를 w x h 흑백 픽셀로 줄인다. 행 순서는 위에서 아래다. */
func grayPixels(_ file: String, _ w: Int, _ h: Int) -> [UInt8] {
  guard let source = CGImageSourceCreateWithURL(URL(fileURLWithPath: file) as CFURL, nil),
        let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else { fail("이미지를 읽지 못했다: \(file)", 1) }
  var pixels = [UInt8](repeating: 0, count: w * h)
  pixels.withUnsafeMutableBytes { raw in
    let ctx = CGContext(data: raw.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w,
                        space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue)
    ctx?.interpolationQuality = .medium
    ctx?.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
  }
  return pixels
}

if a[1] == "diff" {
  guard a.count >= 4 else { fail("사용법: mirror diff <이미지1> <이미지2>") }
  let w = 205, h = 449, top = h / 10, bottom = h - h / 10
  let p1 = grayPixels(a[2], w, h), p2 = grayPixels(a[3], w, h)
  var sum = 0
  for i in (top * w)..<(bottom * w) { sum += abs(Int(p1[i]) - Int(p2[i])) }
  print(String(format: "%.3f", Double(sum) / Double((bottom - top) * w)))
  exit(0)
}
guard let win = mirrorWindow() else { fail("iPhone 미러링 창이 화면에 없다. 미러링을 켜고 창을 지금 데스크톱 공간으로 옮긴다") }

if a[1] == "window" {
  print("x=\(Int(win.origin.x)) y=\(Int(win.origin.y)) width=\(Int(win.width)) height=\(Int(win.height))")
  exit(0)
}

// 배경 입력은 창이 다른 데스크톱 공간에 있으면 거절된다. 앞으로 가져온 뒤 보낸다.
NSRunningApplication.runningApplications(withBundleIdentifier: bundleId).first?.activate()
usleep(250_000)

func pt(_ xi: Int, _ yi: Int) -> CGPoint {
  let x = num(xi), y = num(yi)
  guard x >= 0, y >= 0, x <= win.width, y <= win.height else { fail("좌표 (\(x), \(y)) 가 창(\(Int(win.width))x\(Int(win.height))) 밖이다") }
  return CGPoint(x: win.origin.x + x, y: win.origin.y + y)
}
let src = CGEventSource(stateID: .hidSystemState)
func mouse(_ t: CGEventType, _ p: CGPoint, dx: Double = 0, dy: Double = 0) {
  let e = CGEvent(mouseEventSource: src, mouseType: t, mouseCursorPosition: p, mouseButton: .left)
  e?.setIntegerValueField(.mouseEventClickState, value: 1)
  if dx != 0 || dy != 0 {
    e?.setIntegerValueField(.mouseEventDeltaX, value: Int64(dx))
    e?.setIntegerValueField(.mouseEventDeltaY, value: Int64(dy))
  }
  e?.post(tap: .cghidEventTap)
}
/** p1 에서 p2 까지 steps 번에 나눠 끈다. 한 걸음마다 stepUs 만큼 쉰다. */
func drag(_ p1: CGPoint, _ p2: CGPoint, steps: Int, stepUs: UInt32) {
  mouse(.mouseMoved, p1); usleep(30_000); mouse(.leftMouseDown, p1)
  var prev = p1
  for i in 1...steps {
    let f = Double(i) / Double(steps)
    let q = CGPoint(x: p1.x + (p2.x - p1.x) * f, y: p1.y + (p2.y - p1.y) * f)
    mouse(.leftMouseDragged, q, dx: q.x - prev.x, dy: q.y - prev.y); prev = q; usleep(stepUs)
  }
  mouse(.leftMouseUp, p2)
}

switch a[1] {
case "tap":
  let p = pt(2, 3)
  mouse(.mouseMoved, p); usleep(30_000); mouse(.leftMouseDown, p); usleep(40_000); mouse(.leftMouseUp, p)
case "swipe":
  let ms = num(6)
  drag(pt(2, 3), pt(4, 5), steps: 30, stepUs: UInt32(max(ms, 30) * 1000 / 30))
case "flick":
  drag(pt(2, 3), pt(4, 5), steps: 10, stepUs: 10_000)
case "wheel":
  let p = pt(2, 3), px = Int32(num(4)), n = Int(num(5))
  guard n >= 1 else { fail("횟수는 1 이상이다") }
  mouse(.mouseMoved, p); usleep(50_000)
  for i in 0..<n {
    let e = CGEvent(scrollWheelEvent2Source: src, units: .pixel, wheelCount: 1, wheel1: px, wheel2: 0, wheel3: 0)
    e?.setIntegerValueField(.scrollWheelEventIsContinuous, value: 1)
    e?.setIntegerValueField(.scrollWheelEventScrollPhase, value: i == 0 ? 1 : (i == n - 1 ? 4 : 2))
    e?.location = p; e?.post(tap: .cghidEventTap); usleep(16_000)
  }
case "trackpad":
  let p = pt(2, 3), dy = num(4), steps = a.count > 5 ? Int(num(5)) : 30
  guard steps >= 1 else { fail("걸음 수는 1 이상이다") }
  CGWarpMouseCursorPosition(p)
  mouse(.mouseMoved, p); usleep(50_000)
  /** 제스처 이벤트를 먼저, 같은 phase 의 연속 스크롤 이벤트를 뒤에 보낸다. 필드 번호 55 는 이벤트 종류, 110 은 HID 종류, 132 는 제스처 phase 다 */
  func step(_ delta: Double, _ phase: Int64) {
    if let g = CGEvent(source: nil) {
      g.setIntegerValueField(CGEventField(rawValue: 55)!, value: 29)
      g.setIntegerValueField(CGEventField(rawValue: 110)!, value: 6)
      g.setIntegerValueField(CGEventField(rawValue: 132)!, value: phase)
      g.location = p
      g.post(tap: .cgSessionEventTap)
    }
    guard let e = CGEvent(scrollWheelEvent2Source: nil, units: .pixel, wheelCount: 1, wheel1: Int32(delta.rounded()), wheel2: 0, wheel3: 0) else { return }
    e.setIntegerValueField(.scrollWheelEventIsContinuous, value: 1)
    e.setIntegerValueField(.scrollWheelEventScrollPhase, value: phase)
    e.setDoubleValueField(.scrollWheelEventPointDeltaAxis1, value: delta)
    e.setDoubleValueField(.scrollWheelEventFixedPtDeltaAxis1, value: delta)
    e.setIntegerValueField(.scrollWheelEventDeltaAxis1, value: Int64((delta / 10).rounded()))
    e.location = p
    e.post(tap: .cgSessionEventTap)
    usleep(30_000)
  }
  step(0, 128)
  for i in 0..<steps { step(dy / Double(steps), i == 0 ? 1 : 2) }
  step(0, 4)
case "key":
  let k = CGKeyCode(num(2)), cmd = a.count > 3 && (a[3] == "cmd" || a[3] == "1")
  let d = CGEvent(keyboardEventSource: nil, virtualKey: k, keyDown: true)
  let u = CGEvent(keyboardEventSource: nil, virtualKey: k, keyDown: false)
  if cmd { d?.flags = .maskCommand; u?.flags = .maskCommand }
  d?.post(tap: .cghidEventTap); usleep(30_000); u?.post(tap: .cghidEventTap)
default:
  fail("모르는 명령이다: \(a[1])")
}

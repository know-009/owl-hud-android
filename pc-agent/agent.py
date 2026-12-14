#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
부엉이 PC 에이전트 (Owl PC Agent)

레노버 Y700 '부엉이 비서 HUD' 앱과 같은 Wi-Fi에서 WebSocket으로 연결되어
마우스·키보드 포커스를 빼앗지 않고 볼륨·미디어·브라우저 검색·타이머를 실행한다.

실행:  run_agent.bat 더블클릭  (또는  python agent.py)
종료:  이 창에서 Ctrl+C

프로토콜
  앱 → PC  {"type":"cmd","action":"volume","args":{"delta":1}}
  PC → 앱  {"type":"result","text":"볼륨 올림"}
"""

import argparse
import asyncio
import json
import socket
import sys
import threading
import time
import webbrowser

try:
    import websockets
except ImportError:
    print("websockets 패키지가 필요합니다.")
    print("  python -m pip install -r requirements.txt")
    sys.exit(1)

VERSION = "1.0.0"

# Windows 가상 키 코드
VK = {
    "volume_up": 0xAF,
    "volume_down": 0xAE,
    "volume_mute": 0xAD,
    "media_play_pause": 0xB3,
    "media_next": 0xB0,
    "media_prev": 0xB1,
    "media_stop": 0xB2,
}

SEARCH_URLS = {
    "google": "https://www.google.com/search?q={}",
    "naver": "https://search.naver.com/search.naver?query={}",
    "youtube": "https://www.youtube.com/results?search_query={}",
    "map": "https://map.naver.com/p/search/{}",
}

CLIENTS = set()
LOOP = None


# ----------------------------------------------------------------- 유틸

def setup_console():
    try:
        sys.stdout.reconfigure(encoding="utf-8")
        sys.stderr.reconfigure(encoding="utf-8")
    except Exception:
        pass


def local_ip() -> str:
    """이 PC의 같은 Wi-Fi IP를 찾는다. 실패하면 127.0.0.1."""
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("8.8.8.8", 80))
        return s.getsockname()[0]
    except Exception:
        try:
            return socket.gethostbyname(socket.gethostname())
        except Exception:
            return "127.0.0.1"
    finally:
        s.close()


def press_vk(name: str, times: int = 1) -> bool:
    """Windows 가상 키를 누른다. 포커스를 바꾸지 않는다."""
    code = VK.get(name)
    if code is None:
        return False
    try:
        import ctypes
        user32 = ctypes.windll.user32
    except Exception:
        return False
    for _ in range(max(1, times)):
        user32.keybd_event(code, 0, 0, 0)      # key down
        time.sleep(0.02)
        user32.keybd_event(code, 0, 2, 0)      # key up
        time.sleep(0.04)
    return True


def set_volume_percent(percent: int) -> bool:
    """pycaw가 있으면 정확히 맞추고, 없으면 볼륨 키를 반복해서 누른다."""
    percent = max(0, min(100, int(percent)))
    try:
        from ctypes import cast, POINTER
        from comtypes import CLSCTX_ALL
        from pycaw.pycaw import AudioUtilities, IAudioEndpointVolume
        device = AudioUtilities.GetSpeakers()
        interface = device.Activate(IAudioEndpointVolume._iid_, CLSCTX_ALL, None)
        volume = cast(interface, POINTER(IAudioEndpointVolume))
        volume.SetMasterVolumeLevelScalar(percent / 100.0, None)
        return True
    except Exception:
        # 대략치: 한 단계가 2% 정도
        steps = max(1, abs(percent - 50) // 2)
        key = "volume_up" if percent > 50 else "volume_down"
        return press_vk(key, steps)


def open_url(url: str):
    threading.Thread(target=lambda: webbrowser.open_new_tab(url), daemon=True).start()


def beep(times: int = 2):
    try:
        import winsound
        for _ in range(times):
            winsound.Beep(880, 220)
            time.sleep(0.12)
    except Exception:
        pass


def type_text(text: str) -> bool:
    try:
        import pyautogui
        pyautogui.write(text, interval=0.01)
        return True
    except Exception:
        return False


def press_key(key: str) -> bool:
    try:
        import pyautogui
        pyautogui.press(key)
        return True
    except Exception:
        return False


def screenshot_text() -> str:
    """화면 글자를 읽는다(선택). pytesseract가 없으면 안내만 돌려준다."""
    try:
        import pyautogui
        import pytesseract
    except Exception:
        return "OCR을 쓰려면 pyautogui와 pytesseract, 그리고 Tesseract 설치가 필요해요."
    try:
        img = pyautogui.screenshot()
        text = pytesseract.image_to_string(img, lang="kor+eng")
        text = " ".join(text.split())
        return text[:600] if text else "화면에서 글자를 찾지 못했어요."
    except Exception as e:
        return f"OCR 실패: {e}"


# ----------------------------------------------------------------- 명령 처리

def handle_command(action: str, args: dict) -> dict:
    result = {"type": "result", "action": action, "text": ""}

    if action == "volume":
        delta = int(args.get("delta", 0))
        name = "volume_up" if delta >= 0 else "volume_down"
        ok = press_vk(name, max(1, abs(delta)))
        result["text"] = ("볼륨 올림" if delta >= 0 else "볼륨 내림") if ok else "볼륨 키를 실행하지 못했어요."

    elif action == "set_volume":
        percent = int(args.get("percent", 50))
        ok = set_volume_percent(percent)
        result["text"] = f"볼륨 {percent}%" if ok else "볼륨 조절 실패"

    elif action == "mute":
        ok = press_vk("volume_mute")
        result["text"] = "음소거 토글" if ok else "음소거 실패"

    elif action == "media":
        act = str(args.get("act", "play_pause"))
        mapping = {
            "play_pause": "media_play_pause",
            "next": "media_next",
            "prev": "media_prev",
            "stop": "media_stop",
        }
        ok = press_vk(mapping.get(act, "media_play_pause"))
        result["text"] = {
            "play_pause": "재생/일시정지",
            "next": "다음 곡",
            "prev": "이전 곡",
            "stop": "정지",
        }.get(act, "미디어 키") if ok else "미디어 키를 실행하지 못했어요."

    elif action == "search":
        query = str(args.get("query", "")).strip()
        engine = str(args.get("engine", "google")).lower()
        if not query:
            result["text"] = "검색어가 비었어요"
        else:
            url = SEARCH_URLS.get(engine, SEARCH_URLS["google"]).format(query)
            open_url(url)
            result["text"] = f"'{query}' 새 탭에서 열었어요"

    elif action == "open_url":
        url = str(args.get("url", "")).strip()
        if url.startswith("http"):
            open_url(url)
            result["text"] = "새 탭에서 열었어요"
        else:
            result["text"] = "주소가 올바르지 않아요"

    elif action == "type":
        text = str(args.get("text", ""))
        result["text"] = "입력했어요" if type_text(text) else "입력 실패(영문만 가능)"

    elif action == "key":
        key = str(args.get("key", ""))
        result["text"] = "눌렀어요" if press_key(key) else "키 입력 실패"

    elif action == "screenshot_ocr":
        result["text"] = screenshot_text()

    elif action == "timer":
        seconds = int(args.get("seconds", 60))
        label = str(args.get("label", "타이머"))

        def fire():
            beep(3)
            if LOOP is not None:
                asyncio.run_coroutine_threadsafe(
                    broadcast({"type": "result", "text": f"⏰ {label} 끝!"}), LOOP
                )

        threading.Timer(max(1, seconds), fire).start()
        result["text"] = f"{label} 예약"

    elif action == "memo":
        text = str(args.get("text", ""))
        with open("memo.txt", "a", encoding="utf-8") as f:
            f.write(time.strftime("%Y-%m-%d %H:%M ") + text + "\n")
        result["text"] = "메모 저장"

    elif action == "ping":
        result["text"] = "pong"

    elif action == "status":
        result["text"] = f"{socket.gethostname()} / {local_ip()} / v{VERSION}"

    else:
        result["text"] = f"모르는 명령: {action}"

    return result


async def safe_send(websocket, obj):
    try:
        await websocket.send(json.dumps(obj, ensure_ascii=False))
    except Exception:
        pass


async def broadcast(obj):
    if not CLIENTS:
        return
    message = json.dumps(obj, ensure_ascii=False)
    await asyncio.gather(*[c.send(message) for c in list(CLIENTS)], return_exceptions=True)


async def handle_client(websocket, path=None):
    CLIENTS.add(websocket)
    peer = getattr(websocket, "remote_address", "?")
    print(f"[+] 태블릿 연결됨: {peer}")
    await safe_send(websocket, {
        "type": "hello",
        "agent": "owl-pc-agent",
        "version": VERSION,
        "host": socket.gethostname(),
    })
    try:
        async for raw in websocket:
            try:
                data = json.loads(raw)
            except Exception:
                continue
            if data.get("type") != "cmd":
                continue
            action = str(data.get("action", ""))
            args = data.get("args") or {}
            reply = handle_command(action, args)
            print(f"    {action} {args} -> {reply['text']}")
            await safe_send(websocket, reply)
    except Exception as e:
        print(f"[!] 연결 오류: {e}")
    finally:
        CLIENTS.discard(websocket)
        print(f"[-] 연결 종료: {peer}")


async def serve(host: str, port: int):
    global LOOP
    LOOP = asyncio.get_running_loop()
    ip = local_ip()
    line = "=" * 52
    print(line)
    print("  🦉 부엉이 PC 에이전트  v" + VERSION)
    print(line)
    print("  Y700 앱 설정(⚙)의 'PC 주소'에 이 값을 넣으세요:")
    print()
    print(f"      ws://{ip}:{port}")
    print()
    print("  · 태블릿과 PC가 같은 Wi-Fi에 있어야 합니다.")
    print("  · Windows 방화벽 창이 뜨면 '개인 네트워크' 허용을 눌러 주세요.")
    print("  · 이 창을 닫으면 연결이 끊깁니다. (Ctrl+C 로 종료)")
    print(line)
    async with websockets.serve(handle_client, host, port, ping_interval=20, ping_timeout=20):
        await asyncio.Future()


def main():
    setup_console()
    parser = argparse.ArgumentParser(description="부엉이 PC 에이전트")
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8765)
    args = parser.parse_args()
    try:
        asyncio.run(serve(args.host, args.port))
    except KeyboardInterrupt:
        print("\n종료합니다.")


if __name__ == "__main__":
    main()

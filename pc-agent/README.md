# 부엉이 PC 에이전트

Y700 '부엉이 비서 HUD' 앱이 보내는 명령을 Windows PC에서 실행하는 작은 서버.
마우스·키보드 포커스를 빼앗지 않고 볼륨·미디어 키를 누르고, 브라우저 새 탭을 연다.

## 준비물

- Windows 10 / 11
- Python 3.9 이상 ([python.org](https://www.python.org/downloads/) 설치 시 **Add python.exe to PATH** 체크)

## 실행

1. `run_agent.bat` 더블클릭
2. 처음 한 번은 필요한 패키지를 자동으로 설치한다(인터넷 필요).
3. 검은 창에 이렇게 뜬다:

```
====================================================
  🦉 부엉이 PC 에이전트  v1.0.0
====================================================
  Y700 앱 설정(⚙)의 'PC 주소'에 이 값을 넣으세요:

      ws://192.168.0.12:8765
```

4. 그 주소를 Y700 앱 ⚙ → **PC 주소**에 넣고 저장.
5. 앱 오른쪽 위 배지가 **PC ONLINE** 으로 바뀐다.

## 안 될 때

| 증상 | 확인 |
|---|---|
| 배지가 계속 OFFLINE | 태블릿과 PC가 **같은 Wi-Fi**인지, IP가 맞는지 |
| 연결이 잠깐 됐다 끊김 | Windows 방화벽에서 Python의 **개인 네트워크** 허용 |
| 볼륨이 안 먹음 | 게임이 관리자 권한이면 에이전트도 우클릭 → 관리자 권한으로 실행 |
| `pip` 오류 | `python -m pip install --upgrade pip` 후 다시 실행 |

## 직접 실행

```
python -m pip install -r requirements.txt
python agent.py            # 기본 포트 8765
python agent.py --port 9000
```

## 지원 명령

`volume` · `set_volume` · `mute` · `media`(play_pause/next/prev/stop) · `search`(google/naver/youtube/map)
· `open_url` · `type` · `key` · `screenshot_ocr` · `timer` · `memo` · `ping` · `status`

선택 기능: `screenshot_ocr`는 `pyautogui` + `pytesseract` + Tesseract 설치가 필요하고,
`set_volume`의 정확한 % 조절은 `pycaw`를 설치하면 동작한다.

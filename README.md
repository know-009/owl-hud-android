# 🦉 부엉이 비서 HUD (Owl HUD)

레노버 **Y700** 태블릿을 PC 모니터 아래에 두고 쓰는 **무음 음성 비서**.
화면 속 아기 부엉이가 부르면 날아오고, 눈이 나를 따라오고, PC를 대신 조작한다.
말(TTS)은 하지 않는다 — 매번 조금씩 달라지는 짧은 울음소리로만 대답한다.

| 구성 | 내용 |
|---|---|
| Android 앱 | Kotlin + Jetpack Compose, `com.know.owlhud` |
| PC 에이전트 | Python WebSocket 서버 (`pc-agent/`) |
| 빌드 | GitHub Actions → `app-debug.apk` + Release |

## 1. 앱 설치

1. [Releases](../../releases) 에서 `app-debug.apk` 다운로드
2. 태블릿에 설치 (출처를 알 수 없는 앱 허용)
3. 첫 실행 시 **마이크 · 카메라** 권한 허용
4. 오른쪽 위 **⚙** → API 키 / PC 주소 입력

## 2. PC 에이전트 실행

```
pc-agent/run_agent.bat   ← 더블클릭
```

검은 창에 이렇게 뜨면 성공:

```
====================================================
  🦉 부엉이 PC 에이전트  v1.0.0
====================================================
  Y700 앱 설정(⚙)의 'PC 주소'에 이 값을 넣으세요:

      ws://192.168.0.12:8765
```

그 주소를 앱 ⚙ → **PC 주소**에 그대로 넣고 저장하면 오른쪽 위 배지가 `PC ONLINE` 으로 바뀐다.

- 태블릿과 PC는 **같은 Wi-Fi**
- Windows 방화벽 창이 뜨면 **개인 네트워크** 허용
- Python 설치 시 `Add python.exe to PATH` 체크 필요

## 3. 쓰는 법

| 말 | 하는 일 |
|---|---|
| "부엉아" / "비서야" / "헤드위그" / "딸랑아" | 호출 — 중앙으로 날아와 쳐다봄 |
| "볼륨 올려 / 내려" | PC 볼륨 |
| "음소거" | PC 음소거 토글 |
| "일시정지 / 재생 / 다음 / 이전" | PC 미디어 |
| "부산 날씨 검색해줘" | PC 브라우저 새 탭 |
| "30분 타이머" | 태블릿에서 울리고 울음 + 진동 |
| "메모 우유 사기" | 기기에 저장 |
| 그 밖의 질문 | Groq/Gemini 요약 답변 (설정에 키가 있을 때) |

화면 오른쪽 위 **⚙** 설정, 아래 **🎤** 한 번 눌러 말하기, **🔊** 무음/프라이버시 토글(마이크·카메라 끔).

## 4. 구조

```
app/src/main/java/com/know/owlhud/
  MainActivity.kt     HUD 화면 · 명령 라우팅 · 권한/생명주기
  OwlCanvas.kt        부엉이 캐릭터 Canvas 렌더링 + 애니메이션 상태
  OwlState.kt         표정/동작 상태
  GazeTracker.kt      CameraX + ML Kit 얼굴 추적 (~7fps)
  OwlSynth.kt         AudioTrack 사인파+배음 실시간 합성 (TTS 없음)
  VoiceBrain.kt       상시 음성 인식 + 호출어
  IntentParser.kt     온디바이스 의도 분류 (0.1초)
  AiClient.kt         Groq / Gemini REST
  PcLinkClient.kt     PC WebSocket 클라이언트
  SettingsStore.kt    설정 저장 (SharedPreferences)
pc-agent/
  agent.py            WebSocket 서버 + Windows 가상 키
  run_agent.bat       실행 스크립트
```

## 5. 보안

- 이 저장소에는 **어떤 API 키도 없다.** 앱이 실행 중에 사용자가 넣은 키만 기기 로컬 저장소에 보관한다.
- 서버는 PC 로컬 Wi-Fi(8765)에만 열린다. 외부에 노출하려면 그대로 두지 말 것.

## 6. 직접 빌드

```
gradle assembleDebug
```

CI는 `.github/workflows/build.yml` 이 담당한다 (AGP 8.5.2 / Kotlin 1.9.24 / JDK 17 / Compose 1.6).

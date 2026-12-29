# 프로토콜과 의존성 출처

2026-10-29 최초 확인. 0.7.0의 영상·입력·앱 실행과 USB 연결 자료는 2026-12-22에 확인했습니다. 실기기 검증 범위는 [검증 기록](VALIDATION.md)에 별도로 적었습니다.

| 항목 | 출처 |
|---|---|
| scrcpy 4.1 서버 | https://github.com/Genymobile/scrcpy/releases/tag/v4.1 |
| 포함 바이너리 | https://github.com/Genymobile/scrcpy/releases/download/v4.1/scrcpy-server-v4.1 |
| 미디어 헤더 | https://github.com/Genymobile/scrcpy/blob/v4.1/server/src/main/java/com/genymobile/scrcpy/device/Streamer.java |
| 가상화면과 앱 실행 | https://github.com/Genymobile/scrcpy/blob/v4.1/doc/virtual-display.md |
| 게임패드 전송 | https://github.com/Genymobile/scrcpy/blob/v4.1/doc/gamepad.md |
| 전원·앱 실행·클립보드 처리 | https://github.com/Genymobile/scrcpy/blob/v4.1/server/src/main/java/com/genymobile/scrcpy/control/Controller.java |
| 영상 코덱 식별자 | https://github.com/Genymobile/scrcpy/blob/v4.1/server/src/main/java/com/genymobile/scrcpy/video/VideoCodec.java |
| USB 포그라운드 서비스 | https://developer.android.com/develop/background-work/services/fgs/service-types#connected-device |
| Android 앱 간 드래그 | https://developer.android.com/develop/ui/views/touch-and-input/drag-drop/multi-window |
| Android 게임패드 입력 | https://developer.android.com/develop/ui/views/touch-and-input/game-controllers/controller-input |
| Android 클립보드 | https://developer.android.com/develop/ui/views/touch-and-input/copy-paste |
| 포인터 이동 이벤트 | https://developer.android.com/reference/android/view/MotionEvent |
| 제어 메시지 | https://github.com/Genymobile/scrcpy/blob/v4.1/server/src/main/java/com/genymobile/scrcpy/control/ControlMessageReader.java |
| 가상화면 크기 변경 옵션 | https://github.com/Genymobile/scrcpy/blob/v4.1/server/src/main/java/com/genymobile/scrcpy/Options.java |
| 가상화면 크기 변경 메시지 | https://github.com/Genymobile/scrcpy/blob/v4.1/server/src/main/java/com/genymobile/scrcpy/control/ControlMessage.java |
| 가상화면 크기 재설정 | https://github.com/Genymobile/scrcpy/blob/v4.1/server/src/main/java/com/genymobile/scrcpy/video/NewDisplayCapture.java |
| Android USB 연결 알림과 권한 | https://developer.android.com/develop/connectivity/usb/host |
| Android 포인터 캡처 | https://developer.android.com/develop/ui/views/touch-and-input/gestures/movement |
| 키보드 보고서 참고 | https://github.com/Genymobile/scrcpy/blob/v4.1/app/src/hid/hid_keyboard.c |
| PCM 구성 | https://github.com/Genymobile/scrcpy/blob/v4.1/server/src/main/java/com/genymobile/scrcpy/audio/AudioConfig.java |
| ADB 프로토콜 | https://android.googlesource.com/platform/packages/modules/adb/+/refs/heads/main/protocol.txt |
| ADB RSA 공개키 형식 | https://android.googlesource.com/platform/system/core/+/refs/heads/main/libcrypto_utils/android_pubkey.cpp |
| USB ZLP 처리 참고 | https://github.com/aosp-mirror/platform_system_core/blob/android-10.0.0_r1/adb/client/usb_libusb.cpp |
| 최신 One UI 가상화면 / 보조화면 제약 보고 | https://github.com/sam1am/localdex/blob/main/docs/TECHNICAL.md |
| Windows 측 비교 자료 | https://github.com/maze-mei/DX-Manager |

0.8.0의 앱 독은 프로젝트의 `PhoneAppReader.java`를 사용합니다. 앱 목록이 필요할 때만 태블릿에 설치된 APK를 갤럭시의 임시 경로에 복사하고, 허용된 USB 세션에서 `app_process`로 실행합니다. APK를 갤럭시에 설치하지 않습니다. 목록을 읽은 뒤와 세션 종료 시 임시 파일 삭제를 시도합니다. 강제 분리 시 파일이 남을 수 있습니다. 제조사 정책에 따라 이름과 아이콘을 확인할 수 없으면 scrcpy 목록이나 패키지명 조회로 전환합니다. 추가 라이브러리나 네트워크 접근은 사용하지 않습니다.

서버 버전은 클라이언트 메시지 형식과 함께 **4.1에 고정**했습니다. DX Manager의 번들 버전과 별개입니다. 임의의 다른 버전 바이너리만 교체하면 호환되지 않을 수 있습니다.

```
app/src/main/assets/scrcpy-server-v4.1
size: 733706 bytes
SHA256: deacb991ed2509715160ffdc7907e47b4160eb30d1566217e9047fd5b8850cae
```

서버는 공식 릴리스 바이너리를 수정하지 않고 포함했습니다. 서버 프로토콜과 키보드 descriptor를 참고했으며 다른 Android 수신 앱의 소스는 가져오지 않았습니다. 서버의 Apache-2.0 라이선스는 `app/src/main/assets/LICENSE-scrcpy.txt`, 고지는 `app/src/main/assets/NOTICE.txt`에 있습니다.

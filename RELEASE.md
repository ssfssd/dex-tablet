# DeX Tablet 0.5.0 일반 릴리스

[GitHub 릴리스](https://github.com/ssfssd/dex-tablet/releases/tag/v0.5.0) · [Obtainium 추가와 업데이트](obtainium/README.md) · [기능별 사용법](README.md)

Android 앱 `dev.dextablet`의 versionCode를 3에서 4로 올렸습니다. 0.2.1에 사용한 개발용 서명 인증서를 유지했습니다. Obtainium에 기존 저장소를 등록했다면 **업데이트 확인**을 누르세요. 개발판을 제외해도 0.5.0을 받을 수 있습니다.

| 첨부 파일 | 용도 |
| --- | --- |
| `DeXTablet-0.5.0-debug.apk` | Android 태블릿 설치·업데이트 |
| `DeXTablet-0.5.0-debug.apk.sha256` | APK 무결성 확인 |
| `DeXTablet-0.5.0-source.zip` | 공개 소스·테스트·아이콘·스크립트·Obtainium 설정 |
| `DeXTablet-0.5.0-source.zip.sha256` | 소스 ZIP 무결성 확인 |

APK SHA-256은 `488aab9c8d84682b515fba4753e4594c132bb4b41c062965e1ab9c37e10c3876`입니다. 설치에는 .apk 파일 하나만 사용합니다. 서명 키와 개인 설정은 배포하지 않습니다.

## 주요 변경

- 저지연 디코딩, 새 화면 우선 표시, 입력 이동 병합, 입력이 과도하게 쌓일 때 눌린 상태 해제, 스트림별 수신 흐름 제어
- 전체 화면, 성능 표시, 30·60·90·120 FPS 상한과 해상도·DPI·비트레이트 직접 지정
- 최대 10점 멀티터치, 키보드와 마우스 버튼별 터치 위치 지정 및 누름 유지, 게임 매핑 해제
- 갤럭시별 설정 저장, 같은 기기 자동 재연결 선택, 양방향 텍스트 클립보드, 다중 파일 선택과 순차 전송

합성 테스트 45개, APK 빌드·정렬·서명·버전 비교를 통과했습니다. [검증 기록](VALIDATION.md)에 실제 기기에서 확인할 항목을 정리했습니다. 120 FPS는 요청 상한입니다. 기기에서의 설치, 성능과 게임 호환성은 미검증입니다.

## 이전 Windows 배포

[0.2.1의 Windows ZIP](https://github.com/ssfssd/dex-tablet/releases/download/v0.2.1/DXManager-2.5.0-custom-icons.zip)은 이전 릴리스에서 계속 받을 수 있습니다. 0.5.0 변경 사항은 태블릿 앱에 적용됩니다.

공식 [DX Manager 2.5.0](https://github.com/maze-mei/DX-Manager/releases/tag/v2.5.0) 배포 ZIP을 검증한 뒤 별도 사본에 아이콘만 반영했습니다. upstream의 새 버전이나 공식 배포본이 아닙니다.

- 변경: `DXManager.exe` 네이티브 아이콘 리소스, `tools/scrcpy/scrcpy.png`
- 보존: `.rsrc` 외 실행 파일 섹션, 비아이콘 네이티브 리소스, 나머지 37개 원본 파일
- ZIP SHA-256: `b09b7debe985686b97021709cf365926a8e7d55b6002a940a680f39cccdcd362`
- 원본 및 제삼자 라이선스 고지 포함. 기존 설치 앱과 사용자 설정은 변경하지 않음
- Windows 창·작업표시줄·트레이와 연결된 DeX 화면에서의 실제 표시는 미검증

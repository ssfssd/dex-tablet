# DeX Tablet 0.6.0 일반 릴리스

[GitHub 릴리스](https://github.com/ssfssd/dex-tablet/releases/tag/v0.6.0) · [Obtainium 추가와 업데이트](obtainium/README.md) · [기능별 사용법](README.md)

기존 설치자는 Obtainium에서 **업데이트 확인 → 업데이트**를 선택하세요. 개발판 포함을 켤 필요가 없습니다. 앱 ID `dev.dextablet`와 0.5.0의 개발 서명 인증서를 유지했고, versionCode를 4에서 5로 올렸습니다. 앱을 삭제하지 않고 업데이트하면 기기별 설정과 기존 게임 매핑을 가져옵니다.

| 첨부 파일 | 용도 |
| --- | --- |
| `DeXTablet-0.6.0-debug.apk` | Android 태블릿 설치·업데이트 |
| `DeXTablet-0.6.0-debug.apk.sha256` | APK 무결성 확인 |
| `DeXTablet-0.6.0-source.zip` | 공개 소스·테스트·아이콘·스크립트·Obtainium 설정 |
| `DeXTablet-0.6.0-source.zip.sha256` | 소스 ZIP 무결성 확인 |

APK SHA-256은 `314a4e724aa24079a4303482ba55b7c5c412ebf8c5cfd7cbd76125b505d4c0c6`입니다. 설치할 때는 APK 한 개만 선택하세요. 서명 키와 개인 설정은 배포하지 않습니다.

## 주요 변경

- **화면과 성능**에 60 FPS 우선 자동 선택, 부드러움 우선·사무용·저지연 게임 등 7개 설정, 전체 화면과 회전에 따른 가상화면 크기 변경을 적용했습니다. 성능 표시에서 USB 쓰기, ADB 응답, 디코딩 시간을 구분합니다.
- **성능 자동 조절**을 켜면 부하가 지속될 때 최대 두 번 해상도와 비트레이트를 낮춰 재연결합니다. 창 배치가 달라질 수 있으며 저장한 품질은 유지됩니다.
- **게임 매핑**은 기기별 프로필 최대 32개, 좌표 0.01% 단위 저장, WASD 가상 조이스틱과 마우스 시점을 지원합니다. F9로 게임과 일반 입력을 전환하고 F8로 마우스를 잠급니다. Esc로 잠금을 해제합니다.
- **USB 빠른 연결**을 켠 뒤 첫 화면을 받은 갤럭시는 Android가 USB 권한과 연결 알림을 주면 해당 설정으로 시작합니다. 자동 재연결은 최대 3회로 제한하고, 30초 연속 연결 후 횟수를 초기화합니다.
- **파일 받기**에서 여러 폴더의 선택을 유지합니다. 보내기와 받기 도중 취소할 수 있으며, 같은 연결에서 마지막 전송의 미완료 파일만 재시도할 수 있습니다.

[검증 기록](VALIDATION.md)에 코어 테스트 56개 그룹, Android 15 가상 태블릿, scrcpy 4.1 가상화면과 앱 검사를 정리했습니다. 실제 태블릿과 갤럭시의 USB 연결, 지연과 게임 호환성은 확인이 필요합니다. FPS는 요청 상한입니다.

## 이전 Windows 배포

[0.2.1의 Windows ZIP](https://github.com/ssfssd/dex-tablet/releases/download/v0.2.1/DXManager-2.5.0-custom-icons.zip)은 이전 릴리스에서 계속 받을 수 있습니다. 0.6.0 변경 사항은 태블릿 앱에 적용됩니다.

공식 [DX Manager 2.5.0](https://github.com/maze-mei/DX-Manager/releases/tag/v2.5.0) 배포 ZIP을 검증한 뒤 별도 사본에 아이콘만 반영했습니다. upstream의 새 버전이나 공식 배포본이 아닙니다.

- 변경: `DXManager.exe` 네이티브 아이콘 리소스, `tools/scrcpy/scrcpy.png`
- 보존: `.rsrc` 외 실행 파일 섹션, 비아이콘 네이티브 리소스, 나머지 37개 원본 파일
- ZIP SHA-256: `b09b7debe985686b97021709cf365926a8e7d55b6002a940a680f39cccdcd362`
- 원본 및 제삼자 라이선스 고지 포함. 기존 설치 앱과 사용자 설정은 변경하지 않음
- Windows 창·작업표시줄·트레이와 연결된 DeX 화면에서의 실제 표시는 미검증

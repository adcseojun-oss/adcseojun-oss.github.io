# 사원증 태그 (헬프데스크 패드용)

패드 옆에 세워 두는 안드로이드 공기계 앱이에요. 사원증을 대면 같은 건물 헬프데스크 패드가 바로 알아봐요.

- 앱은 NFC로 사원증을 읽고, 화면 켜두기·전체 화면·앱 업데이트를 맡아요.
- 화면(디자인·기능)은 `https://adcseojun-oss.github.io/pad/tag/` 웹 화면이라 고치면 바로 반영돼요.
- `main`에 올리면 GitHub Actions가 앱을 만들어 [릴리스 `badge-tag`](https://github.com/adcseojun-oss/adcseojun-oss.github.io/releases/tag/badge-tag)에 `BadgeTag.apk`와 `version.txt`를 올려요. 휴대폰 앱이 3시간마다 새 버전을 확인해 설치 화면을 띄워요.
- `keys/badgetag.jks`는 업데이트가 기존 앱 위에 깔리도록 고정해 둔 서명 키예요.

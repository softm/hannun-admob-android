# Hannun AdMob for Android

한눈 Android 앱의 UMP 동의, 하단 네이티브 광고와 적응형 배너 대체, 시간 기반 전면광고, 종료 확인창 광고 생명주기를 공통으로 제공하는 AAR입니다. 운영 광고 ID는 포함하지 않습니다.

## Requirements

- Android `compileSdk 36`, `minSdk 24`
- Java 17
- Google Mobile Ads `25.5.0`
- Google UMP `4.0.0`

앱은 네이티브, 전면, 종료 300×250 지면별로 각각 발급된 ID를 `HannunAdConfig`에 전달해야 합니다. 적응형 배너 대체를 사용할 앱은 배너 전용 ID도 전달합니다. 아직 배너 ID가 발급되지 않은 앱은 두 번째 인수에 `null`을 전달하며, 라이브러리는 다른 지면 ID를 재사용하지 않고 네이티브 광고 실패 시 지면을 숨깁니다. Debug 리소스에는 Google 공식 테스트 ID를 사용합니다.

```java
HannunAdConfig config = new HannunAdConfig(
    getString(R.string.admob_native_ad_unit_id),
    getString(R.string.admob_adaptive_banner_ad_unit_id),
    getString(R.string.admob_interstitial_ad_unit_id),
    getString(R.string.admob_exit_banner_ad_unit_id));
HannunAds ads = new HannunAds(this, findViewById(R.id.adHost), config);
HannunWebViewAds.markNativeAds(webView.getSettings());
ads.start();
```

Activity의 `onResume`, `onPause`, `onDestroy`에서 같은 이름의 메서드를 전달하고, 뒤로가기로 앱을 종료할 때 `showExitConfirmation()`을 호출합니다.

종료 확인창은 준비된 300×250 광고를 표시하고, 광고 실패·광고 비활성 상태에서는 빈 지면을 즉시 제거합니다. 응답이 늦어도 5초 뒤에는 광고 지면을 제거하고 종료 버튼을 활성화해 사용자를 확인창에 가두지 않습니다.

종료 확인창의 기본 왼쪽 버튼은 **개발자 다른 앱보기**입니다. Google Play의 `softmnet` 개발자 앱 목록을 Play 스토어 앱으로 먼저 열고, 실행할 수 없으면 웹 브라우저로 연결합니다. 둘 다 실패하면 안내 토스트를 표시하며 앱을 종료하지 않습니다. 광고 로딩 및 성공 여부와 관계없이 버튼을 사용할 수 있습니다.

기존 세 인수 호출 `showExitConfirmation(onExit, extraActionLabel, extraAction)`은 앱별 사용자 정의 액션을 유지합니다. 명시적으로 null을 전달하면 왼쪽 버튼을 숨깁니다. 기존 두 가지 기본 호출(`showExitConfirmation()`, `showExitConfirmation(onExit)`)에는 별도 앱 코드 없이 기본 버튼이 적용됩니다.

## Verification

```bash
./gradlew test assembleRelease publishReleasePublicationToMavenLocal
```

실제 광고 송출, UMP 지역별 동의, Release ID 및 Play 선언은 소비 앱의 실제 서명 Release에서 별도로 검증해야 합니다.

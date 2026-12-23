package softm.hannun.ads;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.AdLoader;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;
import com.google.android.gms.ads.nativead.NativeAd;
import com.google.android.gms.ads.nativead.NativeAdOptions;
import com.google.android.gms.ads.nativead.NativeAdView;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;

import java.util.function.BooleanSupplier;

/** Shared UMP-gated AdMob lifecycle for Hannun Android apps. */
public final class HannunAds {
    static final long INTERSTITIAL_FIRST_DELAY_MS = 75_000L;
    static final long INTERSTITIAL_COOLDOWN_MS = 180_000L;
    static final int INTERSTITIAL_MAX_PER_SESSION = 3;
    static final long EXIT_AD_WAIT_TIMEOUT_MS = 5_000L;
    static final String DEVELOPER_APPS_LABEL = "개발자 다른 앱보기";
    static final String DEVELOPER_APPS_URL = "https://play.google.com/store/apps/developer?id=softmnet";

    private final Activity activity;
    private final HannunAdConfig config;
    private final LinearLayout section;
    private final FrameLayout host;
    private final Button privacy;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ConsentInformation consent;
    private NativeAd nativeAd;
    private AdView bottomBanner;
    private AdView exitAd;
    private InterstitialAd interstitialAd;
    private AlertDialog activeExitDialog;
    private FrameLayout activeExitSlot;
    private AdView displayedExitAd;
    private FrameLayout pendingExitSlot;
    private Runnable pendingExitTimeout;
    private boolean initialized;
    private boolean destroyed;
    private boolean suppressed;
    private boolean resumed;
    private boolean interstitialLoading;
    private boolean interstitialScheduled;
    private boolean exitAdReady;
    private int interstitialShownCount;
    private long appStartedAt;
    private long lastInterstitialShownAt;

    public HannunAds(@NonNull Activity activity, @NonNull LinearLayout section, @NonNull HannunAdConfig config) {
        this.activity = activity;
        this.section = section;
        this.config = config;
        section.setOrientation(LinearLayout.VERTICAL);
        section.setBackgroundColor(Color.WHITE);
        section.setVisibility(View.GONE);
        privacy = new Button(activity);
        privacy.setText("광고 개인정보 설정");
        privacy.setTextSize(11);
        privacy.setMinHeight(dp(48));
        privacy.setVisibility(View.GONE);
        privacy.setOnClickListener(view -> showPrivacyOptions());
        section.addView(privacy, new LinearLayout.LayoutParams(-2, -2));
        host = new FrameLayout(activity);
        section.addView(host, new LinearLayout.LayoutParams(-1, -2));
    }

    public void start() {
        if (destroyed) return;
        appStartedAt = System.currentTimeMillis();
        consent = UserMessagingPlatform.getConsentInformation(activity);
        consent.requestConsentInfoUpdate(activity, new ConsentRequestParameters.Builder().build(), () -> {
            updatePrivacy();
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity, error -> {
                updatePrivacy();
                maybeLoad();
            });
            maybeLoad();
        }, error -> {
            updatePrivacy();
            maybeLoad();
        });
    }

    public void onResume() {
        resumed = true;
        scheduleInterstitial();
    }

    public void onPause() {
        resumed = false;
    }

    public void showPrivacyOptions() {
        if (!activityAlive()) return;
        UserMessagingPlatform.showPrivacyOptionsForm(activity, error -> {
            if (error != null) Toast.makeText(activity, "광고 개인정보 설정을 열지 못했습니다.", Toast.LENGTH_SHORT).show();
            updatePrivacy();
            maybeLoad();
        });
    }

    /** Temporarily removes and stops ads for safety-critical or distraction-free modes. */
    public void setSuppressed(boolean value) {
        if (destroyed || suppressed == value) return;
        suppressed = value;
        handler.removeCallbacksAndMessages(null);
        interstitialScheduled = false;
        if (value) {
            destroyBottomAd();
            host.removeAllViews();
            interstitialAd = null;
            interstitialLoading = false;
            clearPendingExit();
            destroyCachedExitAd();
            removeDisplayedExitAd();
            updateVisibility(false);
        } else if (initialized && consent != null && consent.canRequestAds()) {
            loadNativeAd();
            loadInterstitialAd();
            loadExitAd();
            scheduleInterstitial();
            updatePrivacy();
        } else {
            maybeLoad();
        }
    }

    private void maybeLoad() {
        if (initialized || destroyed || suppressed || consent == null || !consent.canRequestAds()) return;
        initialized = true;
        MobileAds.initialize(activity, status -> activity.runOnUiThread(() -> {
            if (!activityAlive()) return;
            loadNativeAd();
            loadInterstitialAd();
            loadExitAd();
            scheduleInterstitial();
        }));
    }

    private void loadNativeAd() {
        if (config.nativeUnitId == null) {
            loadAdaptiveBannerFallback();
            return;
        }
        if (!activityAlive()) return;
        new AdLoader.Builder(activity, config.nativeUnitId)
                .forNativeAd(ad -> {
                    if (!activityAlive()) { ad.destroy(); return; }
                    destroyBottomAd();
                    nativeAd = ad;
                    host.removeAllViews();
                    host.addView(render(ad), new FrameLayout.LayoutParams(-1, -2));
                    updateVisibility(true);
                })
                .withAdListener(new com.google.android.gms.ads.AdListener() {
                    @Override public void onAdFailedToLoad(@NonNull LoadAdError error) {
                        loadAdaptiveBannerFallback();
                    }
                })
                .withNativeAdOptions(new NativeAdOptions.Builder().build())
                .build().loadAd(new AdRequest.Builder().build());
    }

    private void loadAdaptiveBannerFallback() {
        if (!activityAlive() || bottomBanner != null || config.adaptiveBannerUnitId == null) {
            host.removeAllViews();
            updateVisibility(false);
            return;
        }
        host.post(() -> {
            if (!activityAlive() || bottomBanner != null || nativeAd != null) return;
            int widthPx = host.getWidth();
            if (widthPx <= 0) widthPx = activity.getResources().getDisplayMetrics().widthPixels;
            DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
            int widthDp = Math.max(1, Math.round(widthPx / metrics.density));
            AdView banner = new AdView(activity);
            banner.setAdUnitId(config.adaptiveBannerUnitId);
            banner.setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, widthDp));
            bottomBanner = banner;
            banner.setAdListener(new com.google.android.gms.ads.AdListener() {
                @Override public void onAdLoaded() {
                    if (bottomBanner != banner || !activityAlive()) { banner.destroy(); return; }
                    host.removeAllViews();
                    host.addView(banner, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
                    updateVisibility(true);
                }

                @Override public void onAdFailedToLoad(@NonNull LoadAdError error) {
                    if (bottomBanner == banner) bottomBanner = null;
                    banner.destroy();
                    host.removeAllViews();
                    updateVisibility(false);
                }
            });
            banner.loadAd(new AdRequest.Builder().build());
        });
    }

    private void loadInterstitialAd() {
        if (config.interstitialUnitId == null) return;
        if (interstitialLoading || interstitialAd != null || !activityAlive()) return;
        interstitialLoading = true;
        InterstitialAd.load(activity, config.interstitialUnitId, new AdRequest.Builder().build(), new InterstitialAdLoadCallback() {
            @Override public void onAdLoaded(@NonNull InterstitialAd ad) {
                interstitialLoading = false;
                interstitialAd = ad;
                ad.setFullScreenContentCallback(new FullScreenContentCallback() {
                    @Override public void onAdDismissedFullScreenContent() {
                        interstitialAd = null;
                        lastInterstitialShownAt = System.currentTimeMillis();
                        loadInterstitialAd();
                        scheduleInterstitial();
                    }

                    @Override public void onAdFailedToShowFullScreenContent(@NonNull AdError error) {
                        interstitialAd = null;
                        loadInterstitialAd();
                        scheduleInterstitial();
                    }
                });
                scheduleInterstitial();
            }

            @Override public void onAdFailedToLoad(@NonNull LoadAdError error) {
                interstitialLoading = false;
                handler.postDelayed(HannunAds.this::loadInterstitialAd, INTERSTITIAL_COOLDOWN_MS);
            }
        });
    }

    private void scheduleInterstitial() {
        if (!initialized || suppressed || !resumed || interstitialScheduled || interstitialShownCount >= INTERSTITIAL_MAX_PER_SESSION) return;
        long now = System.currentTimeMillis();
        long first = Math.max(0L, appStartedAt + INTERSTITIAL_FIRST_DELAY_MS - now);
        long cooldown = lastInterstitialShownAt == 0L ? 0L : Math.max(0L, lastInterstitialShownAt + INTERSTITIAL_COOLDOWN_MS - now);
        interstitialScheduled = true;
        handler.postDelayed(() -> {
            interstitialScheduled = false;
            if (!activityAlive() || !resumed || interstitialShownCount >= INTERSTITIAL_MAX_PER_SESSION) return;
            InterstitialAd ready = interstitialAd;
            if (ready == null) { loadInterstitialAd(); return; }
            interstitialShownCount++;
            ready.show(activity);
        }, Math.max(first, cooldown));
    }

    private void loadExitAd() {
        if (!canRequestExitAd() || exitAd != null || displayedExitAd != null) return;
        AdView ad = new AdView(activity);
        ad.setAdSize(AdSize.MEDIUM_RECTANGLE);
        ad.setAdUnitId(config.exitBannerUnitId);
        exitAd = ad;
        exitAdReady = false;
        ad.setAdListener(new com.google.android.gms.ads.AdListener() {
            @Override public void onAdLoaded() {
                if (displayedExitAd == ad) return; // SDK may refresh an attached banner.
                if (exitAd != ad) return; // Already dismissed, destroyed or superseded.
                if (!canRequestExitAd()) {
                    destroyCachedExitAd();
                    clearPendingExit();
                    return;
                }
                exitAdReady = true;
                attachPendingExitAd();
            }

            @Override public void onAdFailedToLoad(@NonNull LoadAdError error) {
                if (displayedExitAd == ad) {
                    removeDisplayedExitAd();
                    return;
                }
                if (exitAd != ad) return; // A stale callback must not affect a newer dialog.
                destroyCachedExitAd();
                clearPendingExit();
                if (canRequestExitAd()) {
                    handler.postDelayed(HannunAds.this::loadExitAd, INTERSTITIAL_COOLDOWN_MS);
                }
            }
        });
        ad.loadAd(new AdRequest.Builder().build());
    }

    public void showExitConfirmation() {
        showExitConfirmation(activity::finish);
    }

    public void showExitConfirmation(@NonNull Runnable onExit) {
        showExitConfirmation(onExit, DEVELOPER_APPS_LABEL, this::openDeveloperApps);
    }

    private void openDeveloperApps() {
        if (!activityUsable()) return;
        Uri url = Uri.parse(DEVELOPER_APPS_URL);
        boolean opened = openDeveloperAppsWithFallback(
                () -> tryOpenDeveloperApps(new Intent(Intent.ACTION_VIEW, url).setPackage("com.android.vending")),
                () -> tryOpenDeveloperApps(new Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)));
        if (!opened) {
            Toast.makeText(activity, "개발자 앱 목록을 열 수 없습니다.", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean tryOpenDeveloperApps(Intent intent) {
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    static boolean openDeveloperAppsWithFallback(BooleanSupplier playStore, BooleanSupplier web) {
        return playStore.getAsBoolean() || web.getAsBoolean();
    }

    /** Optional app-owned action on the left: overrides the default, or hides it when null. */
    public void showExitConfirmation(@NonNull Runnable onExit, CharSequence extraActionLabel, Runnable extraAction) {
        // Advertising eligibility must never control the ability to leave the app.
        if (!activityUsable() || (activeExitDialog != null && activeExitDialog.isShowing())) return;
        FrameLayout slot = new FrameLayout(activity);
        slot.setVisibility(View.GONE);
        final boolean[] exitConfirmed = {false};
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle("앱을 종료하시겠습니까?")
                .setMessage("계속 이용하거나 앱을 종료할 수 있습니다.")
                .setView(slot)
                .setNegativeButton("계속 이용", null)
                .setPositiveButton("종료", (d, which) -> {
                    exitConfirmed[0] = true;
                    onExit.run();
                });
        if (extraActionLabel != null && extraActionLabel.length() > 0 && extraAction != null) {
            builder.setNeutralButton(extraActionLabel, (d, which) -> extraAction.run());
        }
        AlertDialog dialog = builder.create();
        activeExitDialog = dialog;
        activeExitSlot = slot;
        dialog.setOnShowListener(d -> {
            // Exit is immediately available, even before consent, SDK init or ad loading.
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
            if (!canRequestExitAd()) return;
            pendingExitSlot = slot;
            // Wait only for a possible ad, never for the exit button.
            pendingExitTimeout = this::clearPendingExit;
            handler.postDelayed(pendingExitTimeout, EXIT_AD_WAIT_TIMEOUT_MS);
            if (exitAdReady) attachPendingExitAd();
            else loadExitAd();
        });
        dialog.setOnDismissListener(d -> {
            if (activeExitDialog != dialog) return;
            clearPendingExit();
            removeDisplayedExitAd();
            activeExitSlot = null;
            activeExitDialog = null;
            if (!exitConfirmed[0]) loadExitAd();
        });
        dialog.show();
    }

    private boolean canRequestExitAd() {
        return activityAlive() && initialized && consent != null && consent.canRequestAds()
                && config.exitBannerUnitId != null;
    }

    private void attachPendingExitAd() {
        if (pendingExitSlot == null || !exitAdReady || exitAd == null
                || !canRequestExitAd() || activeExitDialog == null || !activeExitDialog.isShowing()
                || pendingExitSlot != activeExitSlot) return;
        FrameLayout slot = pendingExitSlot;
        AdView ad = exitAd;
        exitAd = null;
        exitAdReady = false;
        displayedExitAd = ad;
        slot.removeAllViews();
        slot.addView(ad, new FrameLayout.LayoutParams(dp(300), dp(250), Gravity.CENTER));
        slot.setVisibility(View.VISIBLE);
        clearPendingExit();
    }

    private void clearPendingExit() {
        if (pendingExitTimeout != null) handler.removeCallbacks(pendingExitTimeout);
        pendingExitSlot = null;
        pendingExitTimeout = null;
    }

    private void destroyCachedExitAd() {
        AdView ad = exitAd;
        exitAd = null;
        exitAdReady = false;
        if (ad != null) ad.destroy();
    }

    private void removeDisplayedExitAd() {
        AdView ad = displayedExitAd;
        displayedExitAd = null;
        if (activeExitSlot != null) {
            activeExitSlot.removeAllViews();
            activeExitSlot.setVisibility(View.GONE);
        }
        if (ad != null) ad.destroy();
    }

    private NativeAdView render(NativeAd ad) {
        NativeAdView view = new NativeAdView(activity);
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(8), dp(14), dp(8));
        TextView title = new TextView(activity);
        title.setText("광고  " + ad.getHeadline());
        title.setTextColor(Color.rgb(27, 43, 41));
        title.setTextSize(14);
        title.setMaxLines(2);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button action = new Button(activity);
        if (ad.getCallToAction() == null) action.setVisibility(View.GONE);
        else { action.setText(ad.getCallToAction()); view.setCallToActionView(action); }
        action.setTextSize(12);
        action.setMinHeight(dp(48));
        row.addView(action, new LinearLayout.LayoutParams(-2, -2));
        view.addView(row, new FrameLayout.LayoutParams(-1, -2));
        view.setHeadlineView(title);
        view.setNativeAd(ad);
        return view;
    }

    private void updatePrivacy() {
        if (destroyed) return;
        boolean required = consent != null && consent.getPrivacyOptionsRequirementStatus()
                == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED;
        privacy.setVisibility(required ? View.VISIBLE : View.GONE);
        updateVisibility(host.getChildCount() > 0);
    }

    private void updateVisibility(boolean hasAd) {
        section.setVisibility(!suppressed && (hasAd || privacy.getVisibility() == View.VISIBLE) ? View.VISIBLE : View.GONE);
    }

    private void destroyBottomAd() {
        if (nativeAd != null) nativeAd.destroy();
        nativeAd = null;
        if (bottomBanner != null) bottomBanner.destroy();
        bottomBanner = null;
    }

    private boolean activityUsable() {
        return !destroyed && !activity.isFinishing() && !activity.isDestroyed();
    }

    private boolean activityAlive() {
        return activityUsable() && !suppressed;
    }

    public void destroy() {
        destroyed = true;
        resumed = false;
        handler.removeCallbacksAndMessages(null);
        destroyBottomAd();
        interstitialAd = null;
        clearPendingExit();
        destroyCachedExitAd();
        removeDisplayedExitAd();
        AlertDialog dialog = activeExitDialog;
        activeExitDialog = null;
        activeExitSlot = null;
        if (dialog != null) dialog.dismiss();
        host.removeAllViews();
        section.setVisibility(View.GONE);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}

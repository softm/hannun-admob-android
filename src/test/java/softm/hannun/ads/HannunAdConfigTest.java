package softm.hannun.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HannunAdConfigTest {
    @Test public void preservesSeparatePlacementIds() {
        HannunAdConfig config = new HannunAdConfig("native", "banner", "interstitial", "exit");
        assertEquals("native", config.nativeUnitId);
        assertEquals("banner", config.adaptiveBannerUnitId);
        assertEquals("interstitial", config.interstitialUnitId);
        assertEquals("exit", config.exitBannerUnitId);
    }

    @Test public void allowsMissingOptionalFallbackBanner() {
        HannunAdConfig config = new HannunAdConfig("native", " ", "interstitial", "exit");
        assertEquals(null, config.adaptiveBannerUnitId);
    }

    @Test public void disablesPlacementsWithMissingIds() {
        HannunAdConfig config = new HannunAdConfig(" ", null, "", null);
        assertEquals(null, config.nativeUnitId);
        assertEquals(null, config.interstitialUnitId);
        assertEquals(null, config.exitBannerUnitId);
    }

    @Test public void developerAppsUsesSharedAccount() {
        assertEquals("개발자 다른 앱보기", HannunAds.DEVELOPER_APPS_LABEL);
        assertEquals("https://play.google.com/store/apps/developer?id=softmnet", HannunAds.DEVELOPER_APPS_URL);
    }

    @Test public void developerAppsPrefersPlayStore() {
        assertTrue(HannunAds.openDeveloperAppsWithFallback(() -> true, () -> {
            throw new AssertionError("Browser must not open if Play Store opens");
        }));
    }

    @Test public void developerAppsFallsBackToWeb() {
        assertTrue(HannunAds.openDeveloperAppsWithFallback(() -> false, () -> true));
    }

    @Test public void developerAppsReportsFailureWhenBothUnavailable() {
        assertFalse(HannunAds.openDeveloperAppsWithFallback(() -> false, () -> false));
    }

    @Test public void enablesExitAfterAdOrFiveSecondWaitFinishes() {
        assertFalse(HannunAds.isExitAllowed(false, false));
        assertTrue(HannunAds.isExitAllowed(true, false));
        assertTrue(HannunAds.isExitAllowed(false, true));
        assertEquals(5_000L, HannunAds.EXIT_AD_WAIT_TIMEOUT_MS);
    }
}

package softm.hannun.ads;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class HannunExitDialogTest {
    private ActivityController<Activity> controller;
    private Activity activity;
    private HannunAds ads;

    @Before public void setUp() {
        controller = Robolectric.buildActivity(Activity.class).setup();
        activity = controller.get();
        LinearLayout root = new LinearLayout(activity);
        activity.setContentView(root);
        ads = new HannunAds(activity, root, new HannunAdConfig(null, null, null, null));
    }

    @After public void tearDown() {
        ads.destroy();
        controller.pause().stop().destroy();
    }

    private AlertDialog dialog() {
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        return dialog;
    }

    private void click(AlertDialog dialog, int which) {
        dialog.getButton(which).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void exitImmediatelyWithoutSdkOrUnitId() {
        AtomicInteger exits = new AtomicInteger();
        ads.showExitConfirmation(exits::incrementAndGet);
        AlertDialog dialog = dialog();
        click(dialog, AlertDialog.BUTTON_POSITIVE);
        assertEquals(1, exits.get());
        assertFalse(dialog.isShowing());
    }

    @Test public void suppressedAdsDoNotSuppressExitControls() {
        ads.setSuppressed(true);
        AtomicInteger exits = new AtomicInteger();
        ads.showExitConfirmation(exits::incrementAndGet);
        AlertDialog dialog = dialog();
        assertEquals(HannunAds.DEVELOPER_APPS_LABEL, dialog.getButton(AlertDialog.BUTTON_NEUTRAL).getText().toString());
        click(dialog, AlertDialog.BUTTON_POSITIVE);
        assertEquals(1, exits.get());
    }

    @Test public void developerAppsWorksWhileAdsSuppressed() {
        ads.setSuppressed(true);
        AtomicInteger exits = new AtomicInteger();
        ads.showExitConfirmation(exits::incrementAndGet);
        click(dialog(), AlertDialog.BUTTON_NEUTRAL);
        Intent intent = shadowOf(activity).getNextStartedActivity();
        assertNotNull(intent);
        assertEquals(Intent.ACTION_VIEW, intent.getAction());
        assertEquals(HannunAds.DEVELOPER_APPS_URL, intent.getDataString());
        assertEquals(0, exits.get());
    }

    @Test public void suppressionDuringOpenDialogKeepsExitEnabled() {
        AtomicInteger exits = new AtomicInteger();
        ads.showExitConfirmation(exits::incrementAndGet);
        AlertDialog dialog = dialog();
        ads.setSuppressed(true);
        assertTrue(dialog.isShowing());
        click(dialog, AlertDialog.BUTTON_POSITIVE);
        assertEquals(1, exits.get());
    }

    @Test public void customActionAndExplicitOptOutRemainCompatible() {
        AtomicInteger actions = new AtomicInteger();
        AtomicInteger exits = new AtomicInteger();
        ads.showExitConfirmation(exits::incrementAndGet, "custom", actions::incrementAndGet);
        AlertDialog dialog = dialog();
        assertEquals("custom", dialog.getButton(AlertDialog.BUTTON_NEUTRAL).getText().toString());
        click(dialog, AlertDialog.BUTTON_NEUTRAL);
        assertEquals(1, actions.get());
        assertEquals(0, exits.get());
        ads.showExitConfirmation(exits::incrementAndGet, null, null);
        assertEquals(View.GONE, dialog().getButton(AlertDialog.BUTTON_NEUTRAL).getVisibility());
    }

    @Test public void backRepeatedDoesNotStackDialogsAndCancelDoesNotExit() {
        AtomicInteger exits = new AtomicInteger();
        ads.showExitConfirmation(exits::incrementAndGet);
        AlertDialog dialog = dialog();
        ads.showExitConfirmation(exits::incrementAndGet);
        assertSame(dialog, dialog());
        click(dialog, AlertDialog.BUTTON_NEGATIVE);
        assertEquals(0, exits.get());
        ads.showExitConfirmation(exits::incrementAndGet);
        assertNotSame(dialog, dialog());
    }

    @Test public void destructionDismissesDialogWithoutInvokingExit() {
        AtomicInteger exits = new AtomicInteger();
        ads.showExitConfirmation(exits::incrementAndGet);
        AlertDialog dialog = dialog();
        ads.destroy();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(dialog.isShowing());
        assertEquals(0, exits.get());
    }
}

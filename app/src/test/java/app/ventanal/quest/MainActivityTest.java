package app.ventanal.quest;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.view.ViewGroup;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public final class MainActivityTest {
    private MainActivity activity;
    private WebView web;

    @Before
    public void open() {
        activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        web = (WebView) ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
    }

    private boolean navigate(String url) {
        return shadowOf(web).getWebViewClient().shouldOverrideUrlLoading(web, new Request(url));
    }

    @Test
    public void abreClaude() {
        assertEquals(BuildConfig.HOME, shadowOf(web).getLastLoadedUrl());
    }

    @Test
    public void claudeSeQuedaDentroYLoDemasSale() {
        assertFalse(navigate("https://claude.ai/chat/1"));
        assertFalse(navigate("https://support.claude.com/"));
        assertNull(shadowOf(activity).getNextStartedActivity());
        for (String url : new String[] {"https://example.com/", "https://claude.ai.malo.com/", "https://noclaude.ai/"}) {
            assertTrue(navigate(url));
            Intent sent = shadowOf(activity).getNextStartedActivity();
            assertEquals(Intent.ACTION_VIEW, sent.getAction());
            assertEquals(url, sent.getDataString());
        }
        assertTrue(navigate("intent://algo#Intent;end"));
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    @Test
    public void googleExplicaComoEntrarConElCorreo() {
        assertTrue(navigate("https://accounts.google.com/o/oauth2/auth"));
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertTrue(shadowOf(dialog).getMessage().toString().contains("correo"));
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    @Test
    public void subeArchivos() {
        AtomicReference<Uri[]> got = new AtomicReference<>();
        shadowOf(web).getWebChromeClient().onShowFileChooser(web, got::set, new Params());
        Intent pick = shadowOf(activity).getNextStartedActivity();
        assertTrue(pick.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
        shadowOf(activity).receiveResult(pick, Activity.RESULT_OK, new Intent().setData(Uri.parse("content://a/1")));
        assertArrayEquals(new Uri[] {Uri.parse("content://a/1")}, got.get());
    }

    @Test
    public void elMicrofonoSoloEsParaClaude() {
        Permission claude = new Permission("https://claude.ai/");
        shadowOf(web).getWebChromeClient().onPermissionRequest(claude);
        assertEquals(Manifest.permission.RECORD_AUDIO, shadowOf(activity).getLastRequestedPermission().requestedPermissions[0]);
        activity.onRequestPermissionsResult(2, new String[] {Manifest.permission.RECORD_AUDIO}, new int[] {PackageManager.PERMISSION_GRANTED});
        assertNotNull(claude.granted);

        Permission other = new Permission("https://example.com/");
        shadowOf(web).getWebChromeClient().onPermissionRequest(other);
        assertTrue(other.denied);
    }

    private static final class Params extends WebChromeClient.FileChooserParams {
        @Override public int getMode() { return MODE_OPEN_MULTIPLE; }
        @Override public String[] getAcceptTypes() { return new String[] {".pdf"}; }
        @Override public boolean isCaptureEnabled() { return false; }
        @Override public CharSequence getTitle() { return null; }
        @Override public String getFilenameHint() { return null; }
        @Override public Intent createIntent() { return new Intent(); }
    }

    private static final class Permission extends PermissionRequest {
        private final Uri origin;
        String[] granted;
        boolean denied;

        Permission(String origin) { this.origin = Uri.parse(origin); }

        @Override public Uri getOrigin() { return origin; }
        @Override public String[] getResources() { return new String[] {RESOURCE_AUDIO_CAPTURE}; }
        @Override public void grant(String[] resources) { granted = resources; }
        @Override public void deny() { denied = true; }
    }

    private static final class Request implements WebResourceRequest {
        private final Uri url;

        Request(String url) { this.url = Uri.parse(url); }

        @Override public Uri getUrl() { return url; }
        @Override public boolean isForMainFrame() { return true; }
        @Override public boolean isRedirect() { return false; }
        @Override public boolean hasGesture() { return true; }
        @Override public String getMethod() { return "GET"; }
        @Override public Map<String, String> getRequestHeaders() { return Map.of(); }
    }
}

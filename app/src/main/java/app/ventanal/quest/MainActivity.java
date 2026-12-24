package app.ventanal.quest;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Set;

/** claude.ai en su propia ventana, con sesión, micrófono, archivos y descargas. */
public final class MainActivity extends Activity {
    private static final Uri HOME = Uri.parse(BuildConfig.HOME);
    private static final String ORIGIN = HOME.getScheme() + "://" + HOME.getEncodedAuthority();
    private static final int PICK_FILES = 1;
    private static final int ASK_MICROPHONE = 2;

    /** La página crea muchas descargas en memoria (blob:), que Android no sabe guardar por sí solo. */
    private static final String SAVE_BLOBS = """
            (() => {
              // La página suele anular la dirección justo después del clic: se guarda el contenido unos segundos más.
              const blobs = new Map();
              const { createObjectURL, revokeObjectURL } = URL;
              URL.createObjectURL = (object) => {
                const url = createObjectURL.call(URL, object);
                if (object instanceof Blob) blobs.set(url, object);
                return url;
              };
              URL.revokeObjectURL = (url) => {
                setTimeout(() => blobs.delete(url), 5000);
                revokeObjectURL.call(URL, url);
              };
              const save = (a) => {
                if (!a || !a.hasAttribute('download') || !/^(blob|data):/.test(a.href)) return false;
                const name = a.download || 'ventanal';
                const content = blobs.has(a.href) ? Promise.resolve(blobs.get(a.href)) : fetch(a.href).then((r) => r.blob());
                content.then((blob) => {
                  const reader = new FileReader();
                  reader.onload = () => descargas.postMessage(JSON.stringify({ name, type: blob.type, data: reader.result.split(',')[1] || '' }));
                  reader.readAsDataURL(blob);
                });
                return true;
              };
              const click = HTMLAnchorElement.prototype.click;
              HTMLAnchorElement.prototype.click = function () { if (this.isConnected || !save(this)) click.call(this); };
              addEventListener('click', (event) => {
                const a = event.target instanceof Element && event.target.closest('a');
                if (save(a)) event.preventDefault();
              }, true);
            })();""";

    private WebView web;
    private ValueCallback<Uri[]> pendingFiles;
    private PermissionRequest pendingMicrophone;
    /** Cierres seguidos del motor web sin que la página llegara a cargar. */
    private int crashes;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        try {
            createWeb();
        } catch (RuntimeException e) {
            Log.e("Ventanal", "Sin WebView", e);
            new AlertDialog.Builder(this)
                    .setMessage("Este visor no tiene el componente web de Android. Actualiza el visor y vuelve a abrir la app.")
                    .setPositiveButton("Cerrar", (dialog, which) -> finish())
                    .setCancelable(false)
                    .show();
            return;
        }
        if (saved == null || web.restoreState(saved) == null) web.loadUrl(BuildConfig.HOME);
    }

    private void createWeb() {
        web = new WebView(this);
        setContentView(web);
        web.requestFocus();
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true); // los artefactos viven en otro dominio

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
                && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            Set<String> origins = Set.of(ORIGIN);
            WebViewCompat.addWebMessageListener(web, "descargas", origins, (view, message, origin, isMain, reply) -> {
                String data = message.getData();
                new Thread(() -> saveBlob(data)).start();
            });
            WebViewCompat.addDocumentStartJavaScript(web, SAVE_BLOBS, origins);
        }
        web.setDownloadListener((url, agent, disposition, type, length) -> {
            if (!URLUtil.isNetworkUrl(url)) return;
            String name = URLUtil.guessFileName(url, disposition, type);
            String cookies = CookieManager.getInstance().getCookie(url);
            new Thread(() -> download(url, name, type, agent, cookies)).start();
        });
        web.setWebViewClient(new Navigation());
        web.setWebChromeClient(new Window());
    }

    // --- Navegación -------------------------------------------------------------

    /** Las páginas de Claude se quedan en la ventana. Las demás se abren en el navegador. */
    private static boolean belongs(Uri uri) {
        String host = String.valueOf(uri.getHost());
        return host.equals(HOME.getHost()) || host.equals("claude.ai") || host.endsWith(".claude.ai")
                || host.equals("claude.com") || host.endsWith(".claude.com");
    }

    /** Devuelve true si la dirección se atendió fuera de la ventana. */
    private boolean openOutside(Uri uri) {
        String host = String.valueOf(uri.getHost());
        if (host.equals("accounts.google.com") || host.equals("appleid.apple.com")) {
            new AlertDialog.Builder(this)
                    .setTitle("Entra con tu correo")
                    .setMessage("Google y Apple solo permiten iniciar sesión desde un navegador. Escribe en Claude el correo de esa misma cuenta y pulsa «Continue with email». "
                            + "Abre en el móvil el enlace que te llegará y escribe aquí el código que te dé.")
                    .setPositiveButton("Entendido", null)
                    .show();
            return true;
        }
        if (belongs(uri) || "about".equals(uri.getScheme()) || "blob".equals(uri.getScheme())) return false;
        String scheme = String.valueOf(uri.getScheme());
        if (scheme.equals("https") || scheme.equals("http") || scheme.equals("mailto")) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (ActivityNotFoundException e) {
                say("No hay ninguna app para abrir ese enlace.");
            }
        }
        return true;
    }

    private final class Navigation extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return request.isForMainFrame() && openOutside(request.getUrl());
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (!request.isForMainFrame()) return;
            new AlertDialog.Builder(MainActivity.this)
                    .setTitle("No se pudo abrir Claude")
                    .setMessage("Comprueba el wifi del visor.\n\n" + error.getDescription())
                    .setPositiveButton("Reintentar", (dialog, which) -> view.reload())
                    .show();
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            crashes = 0;
            CookieManager.getInstance().flush();
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            // El sistema cerró la página por falta de memoria: se vuelve a abrir donde estaba.
            String url = view.getUrl();
            ((ViewGroup) view.getParent()).removeView(view);
            view.destroy();
            createWeb();
            String next = url == null ? BuildConfig.HOME : url;
            if (++crashes < 3) {
                web.loadUrl(next);
            } else {
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage("La página se cierra una y otra vez. Cierra otras apps del visor y reinténtalo.")
                        .setPositiveButton("Reintentar", (dialog, which) -> web.loadUrl(next))
                        .show();
            }
            return true;
        }
    }

    // --- Ventanas, archivos y micrófono -------------------------------------------

    private final class Window extends WebChromeClient {
        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message result) {
            if (!isUserGesture) return false;
            // Una ventana provisional que solo sirve para saber qué dirección se quería abrir.
            WebView probe = new WebView(MainActivity.this);
            probe.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView ignored, WebResourceRequest request) {
                    if (!openOutside(request.getUrl())) web.loadUrl(request.getUrl().toString());
                    probe.post(probe::destroy);
                    return true;
                }
            });
            ((WebView.WebViewTransport) result.obj).setWebView(probe);
            result.sendToTarget();
            return true;
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (pendingFiles != null) pendingFiles.onReceiveValue(null);
            pendingFiles = callback;
            // La lista de tipos de la página mezcla extensiones que el selector no entiende: se muestran todos.
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
            try {
                startActivityForResult(pick, PICK_FILES);
            } catch (ActivityNotFoundException e) {
                pendingFiles = null;
                say("Este visor no tiene selector de archivos.");
                return false;
            }
            return true;
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            boolean microphone = Set.of(request.getResources()).contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE);
            if (!microphone || !belongs(request.getOrigin())) {
                request.deny();
            } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                allowMicrophone(request);
            } else {
                pendingMicrophone = request;
                requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, ASK_MICROPHONE);
            }
        }
    }

    private static void allowMicrophone(PermissionRequest request) {
        request.grant(new String[] {PermissionRequest.RESOURCE_AUDIO_CAPTURE});
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code != ASK_MICROPHONE || pendingMicrophone == null) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) allowMicrophone(pendingMicrophone);
        else pendingMicrophone.deny();
        pendingMicrophone = null;
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code != PICK_FILES || pendingFiles == null) return;
        Uri[] files = null;
        if (result == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                files = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < files.length; i++) files[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) {
                files = new Uri[] {data.getData()};
            }
        }
        pendingFiles.onReceiveValue(files);
        pendingFiles = null;
    }

    // --- Descargas ----------------------------------------------------------------

    private void saveBlob(String message) {
        try {
            JSONObject file = new JSONObject(message);
            byte[] bytes = Base64.decode(file.getString("data"), Base64.DEFAULT);
            save(file.getString("name"), file.getString("type"), out -> out.write(bytes));
        } catch (JSONException | IllegalArgumentException e) {
            Log.e("Ventanal", "Descarga", e);
            say("No se pudo guardar el archivo.");
        }
    }

    private void download(String url, String name, String type, String agent, String cookies) {
        save(name, type, out -> {
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setRequestProperty("User-Agent", agent);
            if (cookies != null) connection.setRequestProperty("Cookie", cookies);
            if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
            try (InputStream in = connection.getInputStream()) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            } finally {
                connection.disconnect();
            }
        });
    }

    private interface Content {
        void writeTo(OutputStream out) throws IOException;
    }

    private void save(String name, String type, Content content) {
        ContentResolver resolver = getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, name);
        if (type != null && !type.isEmpty()) values.put(MediaStore.Downloads.MIME_TYPE, type.split(";")[0]);
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri target = null;
        try {
            target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (target == null) throw new IOException("Descargas no disponible");
            try (OutputStream out = resolver.openOutputStream(target)) {
                content.writeTo(out);
            }
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING, 0);
            resolver.update(target, values, null, null);
            say("Guardado en Descargas: " + name);
        } catch (IOException | RuntimeException e) {
            Log.e("Ventanal", "Descarga", e);
            if (target != null) resolver.delete(target, null, null);
            say("No se pudo guardar el archivo.");
        }
    }

    private void say(String text) {
        runOnUiThread(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
    }

    // --- Ciclo de vida --------------------------------------------------------------

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else moveTaskToBack(true);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override
    protected void onPause() {
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}

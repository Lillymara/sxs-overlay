package com.lmthings.sxsoverlay;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import org.json.JSONArray;
import org.json.JSONObject;
import android.graphics.Rect;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.util.concurrent.TimeUnit;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The floating bubble and the panel it opens. The panel shows sxs.lmthings.com in a WebView, so it has
 * everything the site has (loadouts, level timer) and picks up site updates without a new app.
 *
 * The panel only takes keyboard focus while you're touching it: tap the game and focus goes back to
 * the game, so it never pauses or misses input because of the overlay.
 *
 * Screenshots: the site's "Choose screenshots" opens the phone's photo picker (via PickerActivity),
 * and its "Read the game screen" button (shown only in this app) grabs the screen behind the panel
 * through Android's screen capture, with the bubble and panel hidden, and hands it to the page.
 */
public class OverlayService extends Service {
    private static final String CHANNEL = "overlay";
    private static final String ACTION_STOP = "stop";
    private static final String SITE = "https://sxs.lmthings.com";
    private static final String SITE_HOST = "sxs.lmthings.com";

    /** The running service, for the helper activities to hand their results back to. */
    static OverlayService current;

    private final Handler main = new Handler(Looper.getMainLooper());
    private ValueCallback<Uri[]> pendingFiles;
    private boolean overlaysHidden;

    // Screen reading. One permission prompt per bubble session: the projection and its virtual
    // display stay alive, with no surface (so nothing is drawn) between reads.
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private boolean capturing;
    /** This capture also reads the screen's words (captureText), for the page to find the Skill screen's tabs. */
    private boolean wantText;
    /** This read is using a permission granted for an earlier read (it can stop sending pictures without saying so). */
    private boolean reusedGrant;
    /** Android's text reader (ML Kit, through Google Play services), made on first use. */
    private TextRecognizer textReader;
    private boolean wasTall;

    private WindowManager wm;
    private SharedPreferences prefs;
    private ImageView bubble;
    private WindowManager.LayoutParams bubbleLp;
    private TextView closeTarget;
    private WindowManager.LayoutParams closeLp;
    private PanelRoot panel;
    private WindowManager.LayoutParams panelLp;
    private WebView web;
    /** Whether the panel shows the site itself; alarms are only taken from it. Set on the UI thread, read on the bridge's. */
    private volatile boolean onSite;
    private boolean panelShown;
    /** The panel's header (drag, page buttons), hidden while the panel is a strip. */
    private View panelHead;
    /** Height (dp) of the strip the site asked for, or 0 for the full panel. */
    private int stripDp;
    /** The strip is a bar you can drag up and down (Timers), not pinned to the top (Follow along). */
    private boolean barMode;
    /** The Follow along strip sits at the very top of the screen, beside the camera hole (setTopStrip). */
    private boolean stripTop;
    /** Bridge.barHole()'s answer, worked out on the main thread whenever the bar is placed. */
    private volatile String barHoleJson = "";
    /** The bar's drag handle, down its left edge; only shown in bar mode. */
    private View barGrip;
    private LinearLayout panelCol;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = getSharedPreferences("overlay", MODE_PRIVATE);
        current = this;
        wasTall = tall(screen());
        startInForeground(false);
        addBubble();
        checkForUpdate();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) stopSelf();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (current == this) current = null;
        if (pendingFiles != null) pendingFiles.onReceiveValue(null);
        pendingFiles = null;
        main.removeCallbacksAndMessages(null);
        releaseProjection();
        if (textReader != null) textReader.close();
        textReader = null;
        removeQuietly(bubble);
        removeQuietly(closeTarget);
        if (panelShown) removeQuietly(panel);
        if (web != null) web.destroy();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (panelShown) {
            sizePanel();
            wm.updateViewLayout(panel, panelLp);
        }
        // Folded or unfolded: the safe spot for the bubble is somewhere else on the other screen shape.
        boolean nowTall = tall(screen());
        if (bubbleLp != null && nowTall != wasTall) defaultBubbleSpot();
        wasTall = nowTall;
        keepBubbleOnScreen();
    }

    // ---- Foreground notification (Android needs one to keep the bubble alive) ----

    /** Screen reading needs the service to also be a "screen capture" foreground service while it's on. */
    private void startInForeground(boolean capture) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Bubble", NotificationManager.IMPORTANCE_MIN));
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, OverlayService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("SxS Overlay bubble is on")
                .setContentText(capture ? "Screen reading is on until you stop the bubble." : "Tap the bubble in game to open SxS Tools.")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            if (capture) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            startForeground(1, n, type);
        } else if (Build.VERSION.SDK_INT >= 29 && capture) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, n);
        }
    }

    // ---- Hiding the overlay (while a picker is open, or while the screen is read) ----

    /** Hidden overlays are also untouchable, so touches reach the picker or game underneath. */
    private void setOverlaysHidden(boolean hide) {
        if (overlaysHidden == hide) return;
        overlaysHidden = hide;
        // While the panel is a strip, the bubble stays hidden: the strip has its own buttons.
        hideWindow(bubble, bubbleLp, hide || (panelShown && stripDp > 0));
        if (panelShown) hideWindow(panel, panelLp, hide);
    }

    private void hideWindow(View v, WindowManager.LayoutParams lp, boolean hide) {
        if (v == null || lp == null) return;
        v.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
        if (hide) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (v.getParent() != null) wm.updateViewLayout(v, lp);
    }

    // ---- Picking screenshots for the site's file inputs ----

    private boolean showFileChooser(ValueCallback<Uri[]> callback, WebChromeClient.FileChooserParams params) {
        if (pendingFiles != null) pendingFiles.onReceiveValue(null);
        pendingFiles = callback;
        setOverlaysHidden(true);
        try {
            startActivity(new Intent(this, PickerActivity.class)
                    .putExtra(PickerActivity.EXTRA_MULTIPLE, params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
                    .putExtra(PickerActivity.EXTRA_ACCEPT, params.getAcceptTypes())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (Exception e) {
            deliverFiles(null);
        }
        return true;
    }

    /** From PickerActivity: the picked files, or null if nothing was picked. */
    void deliverFiles(Uri[] uris) {
        main.post(() -> {
            setOverlaysHidden(false);
            if (pendingFiles != null) pendingFiles.onReceiveValue(uris);
            pendingFiles = null;
        });
    }

    // ---- Reading the game screen directly ----

    /** What the site calls. Only pages from the site get to use it. */
    private class Bridge {
        @JavascriptInterface
        public void capture() {
            main.post(() -> {
                String url = web == null ? null : web.getUrl();
                String host = url == null ? null : Uri.parse(url).getHost();
                if (SITE_HOST.equals(host)) requestCapture(false);
            });
        }

        /**
         * capture() that also reads the screen's words on the phone (Android's text reader), sent with the
         * picture as {words: [{t, x0, y0, x1, y1}], width}. Only the Skill screen pages ask for it.
         */
        @JavascriptInterface
        public void captureText() {
            main.post(() -> {
                String url = web == null ? null : web.getUrl();
                String host = url == null ? null : Uri.parse(url).getHost();
                if (SITE_HOST.equals(host)) requestCapture(true);
            });
        }

        @JavascriptInterface
        public int version() {
            return 5;
        }

        /**
         * Follow along: the panel becomes a strip this many dp tall across the top of the screen (over
         * the game's name and power bar), so the game below stays in view and tappable. 0 goes back
         * to the full panel.
         */
        @JavascriptInterface
        public void setStrip(int heightDp) {
            if (!onSite) return;
            main.post(() -> setStripMode(Math.max(0, Math.min(heightDp, 300)), false, false));
        }

        /**
         * Follow along, at the very top of the screen beside the camera hole (app 0.4.7+): like
         * setStrip, but the strip starts at the top edge, clear of the rounded corners, and barHole()
         * says where the hole is so the page keeps its text beside it.
         */
        @JavascriptInterface
        public void setTopStrip(int heightDp) {
            if (!onSite) return;
            main.post(() -> setStripMode(Math.max(0, Math.min(heightDp, 300)), false, true));
        }

        /**
         * Timers: like setStrip, but a slim bar with a handle on its left edge, so it can be dragged up
         * or down to wherever it covers nothing you need; it stays where it's put. 0 goes back.
         */
        @JavascriptInterface
        public void setBar(int heightDp) {
            if (!onSite) return;
            main.post(() -> setStripMode(Math.max(0, Math.min(heightDp, 200)), true, false));
        }

        /**
         * Where the camera hole is while the timers bar (or, from 0.4.7, the setTopStrip strip) sits at the very top of the screen, as
         * {"l":…,"r":…,"b":…} in the page's pixels, so the page keeps its text beside it; "" when the
         * bar isn't at the top (or the phone has no hole there). The page hears "sxs-bar-hole" when it
         * changes (app 0.4.6+).
         */
        @JavascriptInterface
        public String barHole() {
            return onSite ? barHoleJson : "";
        }

        /** Tucks the panel away, back to the bubble. */
        @JavascriptInterface
        public void hidePanel() {
            if (onSite) main.post(OverlayService.this::hidePanel);
        }

        /** Rings at `at` (ms since 1970) with this title and text, even if the bubble is stopped. */
        @JavascriptInterface
        public boolean setAlarm(String id, double at, String title, String text) {
            return onSite && Alarms.set(OverlayService.this, id, (long) at, title, text);
        }

        @JavascriptInterface
        public void cancelAlarm(String id) {
            if (onSite) Alarms.cancel(OverlayService.this, id);
        }

        /** The alarm sound: chime, bell, marimba, fanfare, beeps, sparkle, phone or alarm. */
        @JavascriptInterface
        public String alarmSound() {
            return Alarms.sound(OverlayService.this);
        }

        @JavascriptInterface
        public boolean setAlarmSound(String sound) {
            return onSite && Alarms.setSound(OverlayService.this, sound);
        }

        /** Plays a sound so it can be picked by ear. */
        @JavascriptInterface
        public void playAlarmSound(String sound) {
            if (onSite) Alarms.preview(OverlayService.this, sound);
        }

        /** Like setAlarm, ringing again every `everyMinutes` after that (e.g. 1440 for daily). */
        @JavascriptInterface
        public boolean setRepeatingAlarm(String id, double at, double everyMinutes, String title, String text) {
            return onSite && Alarms.set(OverlayService.this, id, (long) at, Math.round(everyMinutes * 60_000), title, text);
        }

        /** What would keep alarms from being heard (see Alarms.problems), comma-separated; empty when all is well. */
        @JavascriptInterface
        public String alarmProblems() {
            return onSite ? Alarms.problems(OverlayService.this) : "";
        }

        /** Opens the Android settings screen for one of alarmProblems(). */
        @JavascriptInterface
        public void openAlarmSettings(String which) {
            if (!onSite) return;
            main.post(() -> {
                OverlayService.this.hidePanel();
                Alarms.openSettings(OverlayService.this, which);
            });
        }

        /** Rings a test alarm in 10 seconds. */
        @JavascriptInterface
        public boolean testAlarm() {
            return onSite && Alarms.test(OverlayService.this);
        }

        /** When that alarm rings, or 0 when none is set. */
        @JavascriptInterface
        public double alarmAt(String id) {
            return onSite ? Alarms.at(OverlayService.this, id) : 0;
        }
    }

    private void requestCapture(boolean text) {
        if (capturing) return;
        capturing = true;
        wantText = text;
        setOverlaysHidden(true);
        reusedGrant = projection != null;
        if (projection != null) {
            // Give the window manager a moment to take the bubble and panel off the screen.
            main.postDelayed(this::grabFrame, 150);
            return;
        }
        askConsent();
    }

    private void askConsent() {
        try {
            startActivity(new Intent(this, CaptureActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (Exception e) {
            finishCapture(null, "Android wouldn't open the screen-reading prompt.");
        }
    }

    /**
     * The permission from an earlier read gave no picture (it can go quiet, e.g. after the phone was
     * screen recorded over USB, while Android still shows it as sharing): drop it and ask for a new one.
     */
    private void askAgain() {
        reusedGrant = false;
        capturing = false; // so dropping the old permission doesn't end this read as a failure
        releaseProjection();
        capturing = true;
        askConsent();
    }

    /** From CaptureActivity: the answer to Android's "start recording or casting?" prompt. */
    void onCaptureConsent(int result, Intent data) {
        main.post(() -> {
            if (!capturing) return;
            if (result != android.app.Activity.RESULT_OK || data == null) {
                finishCapture(null, "Screen reading wasn't allowed, so nothing was read. You can still pick saved screenshots.");
                return;
            }
            try {
                startInForeground(true);
                MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
                final MediaProjection granted = mpm.getMediaProjection(result, data);
                projection = granted;
                granted.registerCallback(new MediaProjection.Callback() {
                    @Override
                    public void onStop() {
                        // Stopped from the status bar, or the screen locked: ask again next time.
                        // (Only for this permission: an older one being dropped mustn't end a newer one.)
                        main.post(() -> {
                            if (projection == granted) releaseProjection();
                        });
                    }
                }, main);
                DisplayMetrics m = screen();
                reader = ImageReader.newInstance(m.widthPixels, m.heightPixels, PixelFormat.RGBA_8888, 2);
                display = projection.createVirtualDisplay("sxs-overlay-read", m.widthPixels, m.heightPixels, m.densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, null);
            } catch (Exception e) {
                releaseProjection();
                finishCapture(null, "Android wouldn't start screen reading (" + e.getClass().getSimpleName() + ").");
                return;
            }
            // Let the prompt finish closing so the game is what's on screen.
            main.postDelayed(this::grabFrame, 700);
        });
    }

    private void grabFrame() {
        if (!capturing) return;
        if (display == null) {
            finishCapture(null, "Screen reading stopped. Try again.");
            return;
        }
        DisplayMetrics m = screen();
        if (reader.getWidth() != m.widthPixels || reader.getHeight() != m.heightPixels) {
            // Turned since the last read.
            reader.close();
            reader = ImageReader.newInstance(m.widthPixels, m.heightPixels, PixelFormat.RGBA_8888, 2);
            display.resize(m.widthPixels, m.heightPixels, m.densityDpi);
        }
        display.setSurface(reader.getSurface());
        long until = SystemClock.uptimeMillis() + 2500;
        // The first frames can still be on their way; take the newest one after a short wait.
        main.postDelayed(() -> takeLatest(until), 350);
    }

    private void takeLatest(long until) {
        if (!capturing || reader == null) return;
        Image img = null;
        try {
            img = reader.acquireLatestImage();
        } catch (Exception ignored) {
        }
        if (img == null) {
            if (SystemClock.uptimeMillis() < until) main.postDelayed(() -> takeLatest(until), 100);
            else {
                stopFrames();
                if (reusedGrant) askAgain();
                else finishCapture(null, "The screen didn't come through. Try again.");
            }
            return;
        }
        Bitmap bmp;
        try {
            bmp = toBitmap(img);
        } catch (Exception | OutOfMemoryError e) {
            bmp = null;
        } finally {
            img.close();
        }
        stopFrames();
        // Back on screen straight away; the picture is packed up off the main thread.
        setOverlaysHidden(false);
        if (bmp == null) {
            finishCapture(null, "The screen couldn't be read (out of memory). Try again.");
            return;
        }
        final Bitmap shot = bmp;
        final boolean text = wantText;
        final int width = shot.getWidth();
        new Thread(() -> {
            String data = null;
            JSONArray words = text ? readWords(shot) : null;
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 20);
                // JPEG like the phone's own screenshots: a fraction of a PNG's size, which matters
                // because the page decodes it in a WebView that's short on memory.
                shot.compress(Bitmap.CompressFormat.JPEG, 95, out);
                data = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            } catch (Exception | OutOfMemoryError ignored) {
            } finally {
                shot.recycle();
            }
            final String result = data;
            final JSONArray found = words;
            main.post(() -> finishCapture(result, result == null ? "The screen couldn't be read (out of memory). Try again." : null, found, width));
        }, "sxs-shot").start();
    }

    /** Stops drawing into the reader and drops leftover frames, so the next read can't pick up an old one. */
    private void stopFrames() {
        if (display != null) display.setSurface(null);
        if (reader == null) return;
        try {
            Image old;
            while ((old = reader.acquireNextImage()) != null) old.close();
        } catch (Exception ignored) {
        }
    }

    private static Bitmap toBitmap(Image img) {
        Image.Plane p = img.getPlanes()[0];
        ByteBuffer buf = p.getBuffer();
        int w = img.getWidth(), h = img.getHeight();
        int stride = p.getRowStride() / p.getPixelStride();
        Bitmap padded = Bitmap.createBitmap(stride, h, Bitmap.Config.ARGB_8888);
        padded.copyPixelsFromBuffer(buf);
        if (stride == w) return padded;
        Bitmap exact = Bitmap.createBitmap(padded, 0, 0, w, h);
        padded.recycle();
        return exact;
    }

    /**
     * The screen's words, read on the phone by Android's text reader: each word and its box in the
     * picture's pixels. Null if the reader isn't available (no Google Play services, its model still
     * downloading) or takes too long; the page then reads the picture itself.
     */
    private JSONArray readWords(Bitmap shot) {
        try {
            if (textReader == null) textReader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            Text found = Tasks.await(textReader.process(InputImage.fromBitmap(shot, 0)), 4, TimeUnit.SECONDS);
            JSONArray words = new JSONArray();
            for (Text.TextBlock block : found.getTextBlocks())
                for (Text.Line line : block.getLines())
                    for (Text.Element word : line.getElements()) {
                        Rect box = word.getBoundingBox();
                        if (box == null) continue;
                        words.put(new JSONObject().put("t", word.getText()).put("x0", box.left).put("y0", box.top).put("x1", box.right).put("y1", box.bottom));
                    }
            return words;
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    private void finishCapture(String image, String error) {
        finishCapture(image, error, null, 0);
    }

    /** Shows the overlay again and tells the page: {image: data URL} (with {words, width} when read) or {error: message}. */
    private void finishCapture(String image, String error, JSONArray words, int width) {
        capturing = false;
        setOverlaysHidden(false);
        if (web == null) return;
        try {
            JSONObject detail = new JSONObject();
            if (image != null) detail.put("image", image);
            else detail.put("error", error);
            if (image != null && words != null) detail.put("words", words).put("width", width);
            web.evaluateJavascript("window.dispatchEvent(new CustomEvent('sxs-overlay-shot',{detail:" + detail + "}))", null);
        } catch (Exception ignored) {
        }
    }

    private void releaseProjection() {
        if (display != null) display.release();
        display = null;
        if (reader != null) reader.close();
        reader = null;
        MediaProjection p = projection;
        projection = null;
        if (p != null) {
            try {
                p.stop();
            } catch (Exception ignored) {
            }
            if (current == this) startInForeground(false);
        }
        if (capturing) finishCapture(null, "Screen reading stopped. Try again.");
    }

    // ---- Where the game leaves room ----
    //
    // Measured on 39 Sword x Staff screenshots (Character, Bed, Cart, Item, Garden, Loadouts, Season
    // Overview/Gameplay/Progression/Gear, events) at 1080x2340, 1440x3120 and 1848x2448 (Fold, open).
    //  - Phones: nothing is drawn in the top 5.5% of the screen right of the avatar (which takes the
    //    top-left ~20%). The header (title, Rola/currency counters, Type filter) runs from ~5.5% to ~14% (Character's outfit button),
    //    and the bottom bar (back button, tabs) from ~92% down. Everything between is game info.
    //  - Fold (open) and other squarer screens: the top strip is too thin, but a 40dp bubble on the
    //    right edge at 58% height is clear on every screen (below Character's gear icons, above the
    //    level bar and the Season screens' "Highest rating reached", beside the Item grid).

    /** Tall phone screen (the game leaves an empty strip along the top). */
    private static boolean tall(DisplayMetrics m) {
        return m.heightPixels > m.widthPixels * 1.9f;
    }

    /** Height of the empty strip along the top of a tall phone. */
    private static int topStrip(DisplayMetrics m) {
        return Math.round(m.heightPixels * 0.054f);
    }

    /**
     * How far down from the top the camera cut-out reaches (or, when the phone doesn't say, the status
     * bar, where camera holes sit), so the strip and the timers bar start below it.
     */
    private int topSafe() {
        DisplayMetrics m = screen();
        int bottom = 0;
        if (Build.VERSION.SDK_INT >= 29) {
            android.view.DisplayCutout c = wm.getDefaultDisplay().getCutout();
            if (c != null)
                for (android.graphics.Rect r : c.getBoundingRects())
                    if (r.top < m.heightPixels / 4 && r.height() < m.heightPixels / 4) bottom = Math.max(bottom, r.bottom);
        }
        if (bottom == 0 && m.heightPixels > m.widthPixels) {
            int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) bottom = getResources().getDimensionPixelSize(id);
        }
        return bottom + dp(2);
    }

    /** How far in from the side the screen's rounded top corners stop cutting into a bar at the top. */
    private int cornerInset() {
        if (Build.VERSION.SDK_INT < 31) return dp(12);
        int r = 0;
        android.view.RoundedCorner[] cs = {
            wm.getDefaultDisplay().getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT),
            wm.getDefaultDisplay().getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_RIGHT)
        };
        for (android.view.RoundedCorner c : cs) if (c != null) r = Math.max(r, c.getRadius());
        // A bar's text starts about a third of the way into a corner of that size.
        return Math.round(r * 0.3f);
    }

    /** Works out Bridge.barHole() for the bar as just placed, and tells the page when it changed. */
    private void updateBarHole(boolean top) {
        String json = "";
        if (top && Build.VERSION.SDK_INT >= 29) {
            DisplayMetrics m = screen();
            android.view.DisplayCutout c = wm.getDefaultDisplay().getCutout();
            float density = getResources().getDisplayMetrics().density;
            // The page starts after the panel's left edge (and the bar's handle, in bar mode).
            int pageX = panelLp.x + (barMode ? dp(22) : 0);
            if (c != null)
                for (android.graphics.Rect r : c.getBoundingRects())
                    if (r.top < m.heightPixels / 4 && r.height() < m.heightPixels / 4 && r.width() < m.widthPixels / 2) {
                        json = "{\"l\":" + Math.round((r.left - pageX) / density) + ",\"r\":" + Math.round((r.right - pageX) / density)
                            + ",\"b\":" + Math.round(r.bottom / density) + "}";
                        break;
                    }
            // No hole the phone tells us about: still at the top, with no gap to leave.
            if (json.isEmpty()) json = "{\"l\":0,\"r\":0,\"b\":0}";
        }
        if (json.equals(barHoleJson)) return;
        barHoleJson = json;
        if (web != null) web.evaluateJavascript("window.dispatchEvent(new Event('sxs-bar-hole'))", null);
    }

    /** Small enough to fit inside the empty strip on phones. */
    private int bubbleSize() {
        DisplayMetrics m = screen();
        if (m.widthPixels > m.heightPixels) return dp(50);
        if (tall(m)) return Math.max(dp(36), Math.min(dp(54), topStrip(m) - dp(4)));
        return dp(40);
    }

    /** First run: in the empty top strip right of the camera, or on the clear part of the right edge. */
    private void defaultBubbleSpot() {
        DisplayMetrics m = screen();
        int size = bubbleSize();
        if (tall(m)) {
            bubbleLp.x = Math.round(m.widthPixels * 0.80f) - size / 2;
            bubbleLp.y = (topStrip(m) - size) / 2;
        } else {
            bubbleLp.x = m.widthPixels - size - dp(2);
            bubbleLp.y = Math.round(m.heightPixels * 0.58f) - size / 2;
        }
    }

    // ---- Bubble ----

    @SuppressLint("ClickableViewAccessibility")
    private void addBubble() {
        int size = bubbleSize();
        bubble = new ImageView(this);
        bubble.setImageResource(R.drawable.bubble);
        bubble.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bubble.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        bubble.setClipToOutline(true);
        bubble.setElevation(dp(6));
        bubble.setAlpha(0.92f);
        bubble.setContentDescription("SxS Tools");

        bubbleLp = overlayParams(size, size, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        bubbleLp.gravity = Gravity.TOP | Gravity.START;
        // New keys from 0.2.0, so everyone starts from the spot that keeps game info clear.
        if (prefs.contains("bx")) {
            bubbleLp.x = prefs.getInt("bx", 0);
            bubbleLp.y = prefs.getInt("by", 0);
        } else {
            defaultBubbleSpot();
        }

        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        bubble.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = bubbleLp.x;
                        startY = bubbleLp.y;
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!dragging && Math.hypot(dx, dy) > slop) {
                            dragging = true;
                            showCloseTarget(true);
                        }
                        if (dragging) {
                            bubbleLp.x = startX + Math.round(dx);
                            bubbleLp.y = startY + Math.round(dy);
                            wm.updateViewLayout(bubble, bubbleLp);
                            closeTarget.setScaleX(overClose() ? 1.25f : 1f);
                            closeTarget.setScaleY(overClose() ? 1.25f : 1f);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (dragging) {
                            boolean close = overClose();
                            showCloseTarget(false);
                            if (close) {
                                stopSelf();
                                return true;
                            }
                            snapToEdge();
                        } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                            togglePanel();
                        }
                        return true;
                }
                return false;
            }
        });
        wm.addView(bubble, bubbleLp);
        if (prefs.getBoolean("badge", false)) showBadge(true);
        keepBubbleOnScreen();
    }

    /**
     * After a drag: dropped near the top of a phone, it settles into the empty top strip (clear of the
     * avatar on the left and the camera in the middle); anywhere else, it goes to the nearest side.
     */
    private void snapToEdge() {
        DisplayMetrics m = screen();
        int size = bubbleSize();
        if (tall(m) && bubbleLp.y + size / 2 < topStrip(m) * 2) {
            int strip = topStrip(m);
            float cx = bubbleLp.x + size / 2f;
            cx = Math.max(m.widthPixels * 0.27f, Math.min(cx, m.widthPixels - size / 2f - dp(10)));
            if (Math.abs(cx - m.widthPixels / 2f) < m.widthPixels * 0.07f) {
                cx = cx < m.widthPixels / 2f ? m.widthPixels * 0.42f : m.widthPixels * 0.58f;
            }
            bubbleLp.x = Math.round(cx - size / 2f);
            bubbleLp.y = (strip - size) / 2;
        } else {
            bubbleLp.x = bubbleLp.x + size / 2 < m.widthPixels / 2 ? 0 : m.widthPixels - size;
        }
        keepBubbleOnScreen();
    }

    private void keepBubbleOnScreen() {
        if (bubble == null) return;
        DisplayMetrics m = screen();
        int size = bubbleSize();
        if (bubbleLp.width != size) {
            bubbleLp.width = size;
            bubbleLp.height = size;
        }
        bubbleLp.x = Math.max(0, Math.min(bubbleLp.x, m.widthPixels - size));
        bubbleLp.y = Math.max(0, Math.min(bubbleLp.y, m.heightPixels - size));
        wm.updateViewLayout(bubble, bubbleLp);
        prefs.edit().putInt("bx", bubbleLp.x).putInt("by", bubbleLp.y).apply();
    }

    private void showCloseTarget(boolean show) {
        if (closeTarget == null) {
            closeTarget = new TextView(this);
            closeTarget.setText("✕");
            closeTarget.setTextColor(Color.WHITE);
            closeTarget.setTextSize(24);
            closeTarget.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(Color.argb(200, 30, 30, 36));
            bg.setStroke(dp(2), Color.argb(160, 255, 255, 255));
            closeTarget.setBackground(bg);
            closeLp = overlayParams(dp(64), dp(64), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            closeLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            closeLp.y = dp(36);
        }
        if (show && closeTarget.getParent() == null) wm.addView(closeTarget, closeLp);
        if (!show) removeQuietly(closeTarget);
    }

    private boolean overClose() {
        DisplayMetrics m = screen();
        float bx = bubbleLp.x + bubbleLp.width / 2f, by = bubbleLp.y + bubbleLp.height / 2f;
        float cx = m.widthPixels / 2f, cy = m.heightPixels - dp(36) - dp(32);
        return Math.hypot(bx - cx, by - cy) < dp(70);
    }

    // ---- Panel ----

    private void togglePanel() {
        if (panelShown) hidePanel();
        else showPanel();
    }

    // ---- Awake face ----
    // The bubble's face sleeps (eyes closed) until there's something to see: an alarm has rung, or a
    // newer version of the app is out. Then its eyes open until the panel is opened.

    /** An alarm rang: open the bubble's eyes (now, or when it next appears) until the panel opens. */
    static void markReady(Context c) {
        c.getSharedPreferences("overlay", MODE_PRIVATE).edit().putBoolean("badge", true).apply();
        OverlayService s = current;
        if (s != null) s.main.post(() -> s.showBadge(true));
    }

    private void showBadge(boolean on) {
        if (!on) prefs.edit().putBoolean("badge", false).apply();
        if (bubble != null) bubble.setImageResource(on ? R.drawable.bubble_awake : R.drawable.bubble);
    }

    private static final String RELEASES = "https://api.github.com/repos/Lillymara/sxs-overlay/releases/latest";
    private static final String RELEASE_PAGE = "https://github.com/Lillymara/sxs-overlay/releases/latest";
    private static final String UPDATES = "updates";

    /**
     * When the bubble starts and each time the panel opens, at most every 6 hours, asks GitHub for the
     * latest release. One newer than this app opens the bubble's eyes and posts a notification that
     * opens the download page, once per version (the panel also shows the site's note about it).
     */
    private void checkForUpdate() {
        long now = System.currentTimeMillis();
        if (now - prefs.getLong("updateChecked", 0) < 6 * 3_600_000L) return;
        // Counted from now; a failed check tries again in an hour instead.
        prefs.edit().putLong("updateChecked", now).apply();
        new Thread(() -> {
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(RELEASES).openConnection();
                c.setConnectTimeout(10_000);
                c.setReadTimeout(10_000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                if (c.getResponseCode() != 200) {
                    retryUpdateSoon();
                    return;
                }
                StringBuilder b = new StringBuilder();
                try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), "UTF-8"))) {
                    for (String line; (line = r.readLine()) != null; ) b.append(line);
                }
                String tag = new JSONObject(b.toString()).optString("tag_name", "").replaceFirst("^v", "");
                String mine = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                if (newer(tag, mine) && !tag.equals(prefs.getString("updateSeen", ""))) {
                    prefs.edit().putString("updateSeen", tag).apply();
                    markReady(this);
                    notifyUpdate(tag, mine);
                }
            } catch (Exception e) {
                // Offline or GitHub unreachable: try again soon.
                retryUpdateSoon();
            }
        }).start();
    }

    private void retryUpdateSoon() {
        prefs.edit().putLong("updateChecked", System.currentTimeMillis() - 5 * 3_600_000L).apply();
    }

    /** "SxS Overlay 0.4.4 is out": tapping it opens the download page. */
    private void notifyUpdate(String tag, String mine) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm.getNotificationChannel(UPDATES) == null) {
                NotificationChannel ch = new NotificationChannel(UPDATES, "App updates", NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("When a newer version of SxS Overlay is out.");
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse(RELEASE_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent tap = PendingIntent.getActivity(this, 3, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(this, UPDATES)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("SxS Overlay " + tag + " is out")
                    .setContentText("You have " + mine + ". Tap to download the update.")
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .build();
            nm.notify(4242, n);
        } catch (Exception ignored) {
            // Notifications blocked: the bubble's eyes and the panel's note still show it.
        }
    }

    /** Whether version a (like "0.5.0") is newer than b. */
    static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return p > q;
        }
        return false;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s.replaceAll("\\D.*", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void showPanel() {
        showBadge(false);
        checkForUpdate();
        if (panel == null) buildPanel();
        sizePanel();
        wm.addView(panel, panelLp);
        panelShown = true;
        bubble.setAlpha(1f);
        // Keep the bubble above the panel so it can always close it.
        wm.removeView(bubble);
        wm.addView(bubble, bubbleLp);
    }

    private void setStripMode(int dp, boolean bar, boolean top) {
        if (!panelShown || (dp == stripDp && (dp == 0 || (bar == barMode && top == stripTop)))) return;
        stripDp = dp;
        barMode = dp > 0 && bar;
        stripTop = dp > 0 && !bar && top;
        if (panelHead != null) panelHead.setVisibility(dp > 0 ? View.GONE : View.VISIBLE);
        if (barGrip != null) barGrip.setVisibility(barMode ? View.VISIBLE : View.GONE);
        if (panelCol != null) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panelCol.getLayoutParams();
            lp.leftMargin = barMode ? dp(22) : 0;
            panelCol.setLayoutParams(lp);
        }
        sizePanel();
        wm.updateViewLayout(panel, panelLp);
        // The strip has its own buttons; the bubble would sit on top of them.
        hideWindow(bubble, bubbleLp, dp > 0);
    }

    private void hidePanel() {
        if (!panelShown) return;
        if (stripDp > 0) {
            stripDp = 0;
            barMode = false;
            stripTop = false;
            barHoleJson = "";
            if (panelHead != null) panelHead.setVisibility(View.VISIBLE);
            if (barGrip != null) barGrip.setVisibility(View.GONE);
            if (panelCol != null) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panelCol.getLayoutParams();
                lp.leftMargin = 0;
                panelCol.setLayoutParams(lp);
            }
            hideWindow(bubble, bubbleLp, false);
        }
        setPanelFocus(false);
        removeQuietly(panel);
        panelShown = false;
        bubble.setAlpha(0.92f);
    }

    @SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"})
    private void buildPanel() {
        panel = new PanelRoot(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(16, 17, 22));
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), Color.argb(80, 255, 255, 255));
        panel.setBackground(bg);
        panel.setClipToOutline(true);
        panel.setElevation(dp(10));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        panel.addView(col, new FrameLayout.LayoutParams(-1, -1));
        panelCol = col;

        // The bar's handle: drag it to move the bar up or down.
        TextView handle = new TextView(this);
        handle.setText("⠿");
        handle.setTextColor(Color.rgb(170, 170, 180));
        handle.setTextSize(16);
        handle.setGravity(Gravity.CENTER);
        handle.setBackgroundColor(Color.rgb(28, 29, 36));
        handle.setVisibility(View.GONE);
        panel.addView(handle, new FrameLayout.LayoutParams(dp(22), -1, Gravity.START));
        barGrip = handle;
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downY;
            int startY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    downY = e.getRawY();
                    startY = panelLp.y;
                } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    DisplayMetrics m = screen();
                    // Up to the very top of the screen: past the camera line it snaps there when let go.
                    panelLp.y = Math.max(0, Math.min(m.heightPixels - panelLp.height, startY + Math.round(e.getRawY() - downY)));
                    wm.updateViewLayout(panel, panelLp);
                } else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    int y = panelLp.y < topSafe() ? 0 : panelLp.y;
                    prefs.edit().putInt("bary", y).apply();
                    sizePanel();
                    wm.updateViewLayout(panel, panelLp);
                }
                return true;
            }
        });

        // Header: drag it to move the panel; buttons for the most-used pages (Loadouts, the Level Timer,
        // the Cart Upgrade Timer), reload and hide. Everything else is in the site's own menu.
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(10), dp(4), dp(4), dp(4));
        head.setBackgroundColor(Color.rgb(28, 29, 36));
        TextView grip = new TextView(this);
        grip.setText("⠿ SxS");
        grip.setTextColor(Color.rgb(220, 220, 228));
        grip.setTextSize(14);
        head.addView(grip, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(headButton("Loadouts", v -> web.loadUrl(SITE + "/loadouts")));
        head.addView(headButton("Level", v -> web.loadUrl(SITE + "/timer")));
        head.addView(headButton("Cart", v -> web.loadUrl(SITE + "/cart")));
        head.addView(headButton("↻", v -> web.reload()));
        head.addView(headButton("—", v -> hidePanel()));
        col.addView(head, new LinearLayout.LayoutParams(-1, dp(40)));
        panelHead = head;
        head.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = panelLp.x;
                    startY = panelLp.y;
                } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    DisplayMetrics m = screen();
                    panelLp.x = Math.max(0, Math.min(m.widthPixels - panelLp.width, startX + Math.round(e.getRawX() - downX)));
                    panelLp.y = Math.max(0, Math.min(m.heightPixels - dp(60), startY + Math.round(e.getRawY() - downY)));
                    wm.updateViewLayout(panel, panelLp);
                } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                    prefs.edit().putInt("ppx", panelLp.x).putInt("ppy", panelLp.y).putBoolean("pmoved", true).apply();
                }
                return true;
            }
        });

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setTextZoom(100);
        // The panels are small and fixed-size: no zooming, or stray pinches and double taps (dragging the
        // timers bar) enlarge the page a little at a time until it no longer fits.
        s.setSupportZoom(false);
        // The full version (e.g. SxSOverlay/0.4.0), so the site can tell when a newer app is out.
        String version = "0";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        s.setUserAgentString(s.getUserAgentString() + " SxSOverlay/" + version);
        web.setBackgroundColor(Color.rgb(16, 17, 22));
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                onSite = url != null && SITE_HOST.equals(Uri.parse(url).getHost());
                // A new page starts with the full panel; it asks for the strip again if it wants it.
                setStripMode(0, false, false);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                String host = u.getHost() == null ? "" : u.getHost();
                if (host.equals("sxs.lmthings.com") || host.equals("l.lmthings.com")) return false;
                // Anything else (Discord, other sites) opens in the phone's browser.
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    hidePanel();
                } catch (Exception ignored) {
                }
                return true;
            }
        });
        // Without this, the site's "Choose screenshots" button does nothing inside the app.
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                return showFileChooser(callback, params);
            }
        });
        web.addJavascriptInterface(new Bridge(), "SxSOverlay");
        col.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        web.loadUrl(SITE + "/loadouts");
    }

    private TextView headButton(String text, View.OnClickListener click) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), 0, dp(10), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(40, 255, 255, 255));
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(32));
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    /**
     * Landscape: a tall panel on the right. Portrait: between the game's header and its bottom bar,
     * so your currencies stay in view and Back and the tabs stay tappable with the panel open.
     */
    private void sizePanel() {
        if (panelLp == null) {
            panelLp = overlayParams(0, 0, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH);
            panelLp.gravity = Gravity.TOP | Gravity.START;
            panelLp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        }
        DisplayMetrics m = screen();
        if (stripDp > 0) {
            panelLp.height = dp(stripDp);
            // Below the camera cut-out: many phones have a camera hole at the top middle. The timers
            // bar can also sit at the very top, beside the hole; the page keeps its text clear of it.
            int safe = topSafe();
            boolean top = barMode ? prefs.getInt("bary", safe) < safe : stripTop;
            // At the top, clear of the screen's rounded corners.
            int inset = top ? Math.max(dp(4), cornerInset()) : dp(4);
            panelLp.width = m.widthPixels - 2 * inset;
            panelLp.x = inset;
            panelLp.y = top ? 0 : barMode ? Math.max(safe, Math.min(prefs.getInt("bary", safe), m.heightPixels - panelLp.height)) : safe;
            updateBarHole(top);
            return;
        }
        updateBarHole(false);
        boolean landscape = m.widthPixels > m.heightPixels;
        if (landscape) {
            panelLp.width = Math.min(m.widthPixels - dp(70), Math.max(dp(380), Math.round(m.widthPixels * 0.5f)));
            panelLp.height = Math.round(m.heightPixels * 0.94f);
        } else {
            float top = tall(m) ? 0.145f : 0.10f, bottom = tall(m) ? 0.915f : 0.885f;
            panelLp.width = Math.round(m.widthPixels * 0.96f);
            panelLp.height = Math.round(m.heightPixels * (bottom - top));
        }
        if (prefs.getBoolean("pmoved", false)) {
            panelLp.x = prefs.getInt("ppx", 0);
            panelLp.y = prefs.getInt("ppy", 0);
        } else {
            panelLp.x = landscape ? m.widthPixels - panelLp.width - dp(8) : (m.widthPixels - panelLp.width) / 2;
            panelLp.y = landscape ? (m.heightPixels - panelLp.height) / 2 : Math.round(m.heightPixels * (tall(m) ? 0.145f : 0.10f));
        }
        panelLp.x = Math.max(0, Math.min(panelLp.x, m.widthPixels - panelLp.width));
        panelLp.y = Math.max(0, Math.min(panelLp.y, m.heightPixels - dp(60)));
    }

    /** Focus (for typing, and the Back key) only while the panel is being used. */
    private void setPanelFocus(boolean focus) {
        if (panelLp == null) return;
        boolean has = (panelLp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0;
        if (has == focus) return;
        if (focus) panelLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        else panelLp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        if (panelShown) wm.updateViewLayout(panel, panelLp);
    }

    /** The panel's root: hands focus to the panel when touched, back to the game when you touch outside. */
    private class PanelRoot extends FrameLayout {
        PanelRoot(Context c) {
            super(c);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                setPanelFocus(false);
                return true;
            }
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) setPanelFocus(true);
            return super.dispatchTouchEvent(e);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent e) {
            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if (e.getAction() == KeyEvent.ACTION_UP) {
                    if (web != null && web.canGoBack()) web.goBack();
                    else hidePanel();
                }
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
    }

    // ---- Helpers ----

    private WindowManager.LayoutParams overlayParams(int w, int h, int flags) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        // Positions are measured from the very top of the screen, camera cut-out included, which is
        // where the bubble's empty strip is.
        if (Build.VERSION.SDK_INT >= 30) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        else if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        return lp;
    }

    private DisplayMetrics screen() {
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return m;
    }

    private void removeQuietly(View v) {
        if (v == null || v.getParent() == null) return;
        try {
            wm.removeView(v);
        } catch (Exception ignored) {
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}

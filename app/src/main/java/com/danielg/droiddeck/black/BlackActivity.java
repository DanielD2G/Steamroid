package com.danielg.droiddeck.black;

import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import com.droiddeck.launcher.FrontEndActivity;
import android.widget.FrameLayout;
import android.content.Intent;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import com.droiddeck.launcher.R;
import com.droiddeck.launcher.ui.EdgeBack;
import com.droiddeck.launcher.black.BlackFrames;
import com.droiddeck.launcher.black.BlackHost;
import com.droiddeck.launcher.black.BlackLoading;
import com.droiddeck.launcher.black.BlackOverlay;
import com.droiddeck.launcher.session.FrameEngine;
import com.droiddeck.launcher.session.LibraryRefresh;
import com.droiddeck.launcher.session.PictureScaler;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;

/** Shows a game that Black runs. Package, class and native names are the JNI contract of Black's android/screen.cpp. */
@RequiresApi(31)
public final class BlackActivity extends ComponentActivity implements SurfaceHolder.Callback, InputManager.InputDeviceListener {
    private static native void serve();
    private static native void display(Surface surface, int w, int h, int primary, int alternate);
    private static native void refresh(float requested, long period);
    private static native void vsync(long timestamp);
    private static native void controller(boolean connected, boolean hasTouch, int buttons, short lx, short ly,
                                          short rx, short ry, int lt, int rt);
    private static native int frames();
    // Steamroid's own, missing in the display library of an older external Black.
    private static native void limit(int fps, boolean even);
    private static native int latches(int since, long[] times);
    private static native int picture();
    private static native void output(int scaler, int sharpness, int engine);
    private static native void outputInfo(long[] into);
    private static native boolean leave();
    private static native boolean enter(Surface surface, int w, int h);
    private static native void replaceScaler(boolean on);
    private static native void gameScaler(int[] into);

    /** Frames Android has shown since the display library was loaded; the library must be loaded. */
    public static int shownFrames() { return frames(); }

    private static native void stopServing();

    private static final java.util.Set<String> loaded = new java.util.HashSet<>();
    private static String screenId;
    private static boolean replaceable;
    // A method the library lacks may still be bound to the one before it, so calling it would not fail.
    private static volatile boolean paces, times, looks, scales, stays, replaces;
    private static Thread server;

    /**
     * Serves games with this build of Black's display library, in place of the one in use. False when either cannot be
     * swapped, so only a restart of the app changes it. Call it only while no game runs.
     */
    public static synchronized boolean useScreen(File library, File scratch) throws IOException {
        String id = com.droiddeck.launcher.core.Hashes.sha256(library);
        if (id.equals(screenId)) {
            if (!server.isAlive()) startServer();
            return true;
        }
        boolean next = com.droiddeck.launcher.black.BlackVersions.replaceable(library);
        if (server != null) {
            if (!replaceable || !next || !stopServer()) return false;
        }
        try {
            // Loading a path again would neither load nor register anything.
            File file = library;
            if (loaded.contains(library.getPath())) {
                file = new File(scratch, "screen-" + loaded.size() + ".so");
                scratch.mkdirs();
                file.delete();
                java.nio.file.Files.copy(library.toPath(), file.toPath());
            }
            System.load(file.getPath());
            loaded.add(file.getPath());
        } catch (IOException | LinkageError e) {
            if (server != null) startServer();
            throw new IOException("Black's display library did not load", e);
        }
        screenId = id;
        replaceable = next;
        paces = com.droiddeck.launcher.black.BlackVersions.has(library, "limit");
        times = com.droiddeck.launcher.black.BlackVersions.has(library, "latches");
        looks = com.droiddeck.launcher.black.BlackVersions.has(library, "picture");
        scales = com.droiddeck.launcher.black.BlackVersions.has(library, "outputInfo");
        stays = com.droiddeck.launcher.black.BlackVersions.has(library, "enter");
        replaces = com.droiddeck.launcher.black.BlackVersions.has(library, "gameScaler");
        startServer();
        return true;
    }

    private static void startServer() {
        server = new Thread(BlackActivity::serve, "Black display");
        server.start();
    }

    private static boolean stopServer() {
        if (server.isAlive()) stopServing();
        try {
            server.join(3000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return !server.isAlive();
    }

    private static final int LOG_BYTES = 48 * 1024;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static BlackActivity foreground;
    /** The screen Black presents on. A closing one loses its surface after the next one has given its own. */
    private static BlackActivity presenting;
    private static volatile boolean playing;

    private SurfaceView screen;
    private BlackHost.Game game;
    private boolean pacing, failed;
    private BlackOverlay overlay;
    private BlackLoading loading;
    private int preferredFps;

    private final DisplayManager.DisplayListener modes = new DisplayManager.DisplayListener() {
        @Override public void onDisplayChanged(int id) {
            Display d = screen.getDisplay();
            if (d != null && d.getDisplayId() == id) updateMode();
        }
        @Override public void onDisplayAdded(int id) {}
        @Override public void onDisplayRemoved(int id) {}
    };

    private final Choreographer.FrameCallback clock = new Choreographer.FrameCallback() {
        @Override public void doFrame(long time) {
            if (!pacing) return;
            vsync(time);
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private static final BlackFrames.Screen frames = new BlackFrames.Screen() {
        @Override public boolean pace(int fps, boolean even) {
            if (paces) limit(fps, even);
            return paces;
        }
        @Override public int latches(int since, @NonNull long[] into) {
            return times ? BlackActivity.latches(since, into) : -1;
        }
        @Override public int count() { return BlackActivity.frames(); }
        @Override public boolean picture(@NonNull PictureScaler scaler, int sharpness, @NonNull FrameEngine frames) {
            if (scales) output(scaler.ordinal(), sharpness, frames.ordinal());
            return scales;
        }
        @Override public boolean pictureInfo(@NonNull long[] into) {
            if (scales) outputInfo(into);
            return scales && into[0] > 0;
        }
        @Override public boolean replaceUpscaler(boolean on) {
            if (replaces) replaceScaler(on);
            return replaces;
        }
        @Override public boolean upscalerInfo(@NonNull int[] into) {
            if (replaces) gameScaler(into);
            return replaces && into[0] > 0;
        }
    };

    /** Called by Black's display server on its own thread. */
    private static void session(boolean on, boolean local, int preferredFps) {
        playing = on;
        main.post(() -> {
            BlackActivity a = foreground;
            if (a != null) a.showSession(on, local, preferredFps);
        });
    }

    public static void gameEnded(BlackHost.Game ended, String reason) {
        main.post(() -> {
            BlackActivity a = foreground;
            if (a == null || a.game != ended) return;
            if (reason == null) {
                a.returnFromGame();
                return;
            }
            a.failed = true;
            a.showSession(false, true, 0);
            a.loading.failed(reason);
        });
    }

    private void showSession(boolean on, boolean local, int preferred) {
        screen.setKeepScreenOn(on);
        if (on) loading.connected();
        else loading.disconnected();
        overlay.show(on && !loading.getCovering());
        DisplayManager displays = getSystemService(DisplayManager.class);
        displays.unregisterDisplayListener(modes);
        preferredFps = preferred;
        if (on) {
            if (local && !pacing) {
                pacing = true;
                Choreographer.getInstance().postFrameCallback(clock);
            }
            updateMode();
            displays.registerDisplayListener(modes, main);
        } else {
            stopPacing();
            clearTouch();
        }
        report();
    }

    private void updateMode() {
        Display d = screen.getDisplay();
        if (d == null || !pacing) return;
        Display.Mode best = overlay.mode(d, preferredFps);
        if (getWindow().getAttributes().preferredDisplayModeId == 0)
            LibraryRefresh.beforeGameMode(d.getDisplayId(), d.getMode());
        preferMode(best.getModeId());
        refresh(best.getRefreshRate(), Math.round(1e9 / d.getRefreshRate()));
    }

    private void preferMode(int id) {
        WindowManager.LayoutParams params = getWindow().getAttributes();
        if (params.preferredDisplayModeId == id) return;
        params.preferredDisplayModeId = id;
        getWindow().setAttributes(params);
    }

    private void stopPacing() {
        if (!pacing) return;
        pacing = false;
        Choreographer.getInstance().removeFrameCallback(clock);
        refresh(0, 0);
        preferMode(0);
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, android.R.anim.fade_in, 0);
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, android.R.anim.fade_out);
        }
        screen = new SurfaceView(this);
        screen.getHolder().addCallback(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(screen);

        loading = new BlackLoading(this, new BlackLoading.Screen() {
            @Override public int picture() { return looks ? BlackActivity.picture() : -1; }
            @Override public int frames() { return BlackActivity.frames(); }
        }, () -> overlay.show(playing), this::closeGame, this::showLog, this::finish);
        overlay = new BlackOverlay(this, frames, this::updateMode, () -> {
            clearPad();
            report();
        }, this::closeGame, () -> stays ? this::openLibrary : null);
        // Added before the overlay's own, which close its menu first.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        setContentView(root);
        overlay.attach(root);
        // Over the performance HUD.
        loading.attach(root);
        EdgeBack.install(getWindow(), () -> getOnBackPressedDispatcher().onBackPressed());

        WindowInsetsController insets = getWindow().getInsetsController();
        insets.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        insets.hide(WindowInsets.Type.systemBars());
        follow();
    }

    /** Takes the game the launcher announced last; an activity Android recreates with no game has nothing to show. */
    private void follow() {
        BlackHost.Game next = BlackHost.getCurrent();
        if (next == null || (next.getEnded() && next != game)) {
            finish();
            return;
        }
        if (next == game) return;
        game = next;
        failed = false;
        loading.follow(next);
        overlay.follow(next.getAppId());
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        follow();
        // The display library may have changed since this surface was given to the last one. A game that waits takes its own.
        if (screen.getHolder().getSurface().isValid() && (game == null || !game.getPaused())) {
            Rect size = screen.getHolder().getSurfaceFrame();
            display(screen.getHolder().getSurface(), size.width(), size.height(), -1, -1);
            report();
        }
        ready();
    }

    private void closeGame() {
        if (!failed && game != null) game.quit();
        returnFromGame();
    }

    private void returnFromGame() {
        if (!isFinishing() && game != null && game.getReturnToLibrary()) openLibrary();
        finish();
    }

    private void openLibrary() {
        startActivity(new Intent(this, FrontEndActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
    }

    private void back() {
        if (failed || game == null || game.getEnded()) {
            returnFromGame();
            return;
        }
        if (loading.getCovering()) {
            closeGame();
            return;
        }
        if (playing) overlay.open(!screen.isInTouchMode());
        else confirmClose();
    }

    private void confirmClose() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.black_close_title)
                .setMessage(R.string.black_close_body)
                .setPositiveButton(R.string.black_close_game, (d, w) -> closeGame())
                .setNegativeButton(R.string.black_keep_playing, null)
                .show();
    }

    private static String tail(File file) {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long from = Math.max(0, in.length() - LOG_BYTES);
            byte[] bytes = new byte[(int) (in.length() - from)];
            in.seek(from);
            in.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private void showLog() {
        if (game == null) return;
        String lines = tail(game.getLog());
        TextView body = new TextView(this);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextSize(11);
        body.setTextIsSelectable(true);
        body.setText(lines.isEmpty() ? getString(R.string.black_log_empty) : lines);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(game.getLog().getName())
                .setView(scroll)
                .setPositiveButton(R.string.black_back, null)
                .show();
    }

    private void ready() {
        if (game != null && screen.getHolder().getSurface().isValid()) game.getReady().countDown();
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {}
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (game != null && game.getPaused()) {
            presenting = this;
            boolean back = enter(holder.getSurface(), width, height);
            game.resume(this);
            if (back) {
                report();
                return;
            }
        }
        Canvas c = holder.lockHardwareCanvas();
        if (c != null) {
            c.drawColor(Color.BLACK);
            holder.unlockCanvasAndPost(c);
        }
        presenting = this;
        display(holder.getSurface(), width, height, -1, -1);
        ready();
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        if (presenting == this) {
            presenting = null;
            if (stays && playing && game != null && game.pause(this)) {
                if (leave()) return;
                game.resume(this);
            }
            display(null, 0, 0, -1, -1);
        }
        // Black cannot present without this surface, so the game ends with it.
        if (game != null && !game.getEnded()) game.quit();
    }

    @Override protected void onStart() {
        super.onStart();
        foreground = this;
        getSystemService(InputManager.class).registerInputDeviceListener(this, null);
        devices();
        if (playing) showSession(true, true, preferredFps);
        // With another game open, that one is on its way to this screen.
        else if (game != null && game.getEnded() && !failed && !BlackHost.INSTANCE.getPlaying()) returnFromGame();
    }

    @Override protected void onStop() {
        if (foreground == this) foreground = null;
        overlay.show(false);
        loading.stop();
        screen.setKeepScreenOn(false);
        stopPacing();
        getSystemService(DisplayManager.class).unregisterDisplayListener(modes);
        getSystemService(InputManager.class).unregisterInputDeviceListener(this);
        super.onStop();
    }

    private int keys, hat, lt, rt, touchButtons;
    private short lx, ly, rx, ry, touchX, touchY;
    private boolean connected, touching;

    private void clearTouch() {
        touching = false;
        touchButtons = 0;
        touchX = touchY = 0;
    }

    private void clearPad() {
        clearTouch();
        keys = hat = lt = rt = 0;
        lx = ly = rx = ry = 0;
    }

    private void report() {
        controller(connected || playing, true, keys | hat | touchButtons, touching ? touchX : lx,
                touching ? touchY : ly, rx, ry, lt, rt);
    }

    private int edge() { return Math.round(getResources().getDisplayMetrics().density * EdgeBack.EDGE_DP); }

    private boolean playable() { return !loading.getCovering() && !overlay.isOpen(); }

    private boolean held;
    private float heldY;

    /** A finger that lands on a side may be going back, so it is not the game's until it moves along the side or another joins. */
    private boolean hold(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            heldY = e.getY();
            held = e.getX() <= edge() || e.getX() >= screen.getWidth() - edge();
        } else if (action == MotionEvent.ACTION_POINTER_DOWN || Math.abs(e.getY() - heldY) > 2 * edge()) {
            held = false;
        }
        return held;
    }

    // Without a controller: the left half is the left stick; the right half is B above and A below.
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!playing || !playable()) return super.onTouchEvent(e);
        if (hold(e)) return true;
        int action = e.getActionMasked();
        clearTouch();
        if (action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) {
            for (int i = 0; i < e.getPointerCount(); ++i) {
                if (action == MotionEvent.ACTION_POINTER_UP && i == e.getActionIndex()) continue;
                float x = e.getX(i) / screen.getWidth(), y = e.getY(i) / screen.getHeight();
                if (x < .5f) {
                    touching = true;
                    touchX = stick((x - .25f) * 5);
                    touchY = stick((.5f - y) * 3);
                } else {
                    touchButtons |= y < .5f ? 0x2000 : 0x1000;
                }
            }
        }
        report();
        return true;
    }

    private void devices() {
        connected = false;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual() && (d.supportsSource(InputDevice.SOURCE_GAMEPAD) ||
                    d.supportsSource(InputDevice.SOURCE_JOYSTICK))) connected = true;
        }
        if (!connected) clearPad();
        report();
    }
    @Override public void onInputDeviceAdded(int id) { devices(); }
    @Override public void onInputDeviceRemoved(int id) { devices(); }
    @Override public void onInputDeviceChanged(int id) { devices(); }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) return;
        clearPad();
        report();
    }

    private static int buttonBit(int key) {
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP: return 0x1;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 0x2;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 0x4;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 0x8;
            case KeyEvent.KEYCODE_BUTTON_START: return 0x10;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return 0x20;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return 0x40;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return 0x80;
            case KeyEvent.KEYCODE_BUTTON_L1: return 0x100;
            case KeyEvent.KEYCODE_BUTTON_R1: return 0x200;
            case KeyEvent.KEYCODE_BUTTON_A: return 0x1000;
            case KeyEvent.KEYCODE_BUTTON_B: return 0x2000;
            case KeyEvent.KEYCODE_BUTTON_X: return 0x4000;
            case KeyEvent.KEYCODE_BUTTON_Y: return 0x8000;
            default: return 0;
        }
    }

    @Override public boolean dispatchKeyEvent(@NonNull KeyEvent e) {
        if (overlay.onKey(e)) return true;
        // Left alone, the guide button makes Android go to its own home screen.
        if (e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_MODE) return true;
        if (loading.getCovering() && e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) back();
            return true;
        }
        int bit = buttonBit(e.getKeyCode());
        boolean pad = e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_DPAD);
        if (bit == 0 || !pad || !playable()) return super.dispatchKeyEvent(e);
        // A button still held from the menu only repeats, and is not a press for the game.
        if (e.getRepeatCount() > 0) return true;
        keys = e.getAction() == KeyEvent.ACTION_DOWN ? keys | bit : keys & ~bit;
        report();
        return true;
    }

    private static short stick(float v) {
        return (short) Math.round(32767 * Math.max(-1f, Math.min(1f, v)));
    }

    private static int trigger(MotionEvent e, int axis, int alternate) {
        return Math.round(255 * Math.min(1f, Math.max(e.getAxisValue(axis), e.getAxisValue(alternate))));
    }

    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || !playable())
            return super.onGenericMotionEvent(e);
        lx = stick(e.getAxisValue(MotionEvent.AXIS_X));
        ly = stick(-e.getAxisValue(MotionEvent.AXIS_Y));
        rx = stick(e.getAxisValue(MotionEvent.AXIS_Z));
        ry = stick(-e.getAxisValue(MotionEvent.AXIS_RZ));
        lt = trigger(e, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE);
        rt = trigger(e, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS);
        float x = e.getAxisValue(MotionEvent.AXIS_HAT_X), y = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        hat = (x < -.5f ? 4 : x > .5f ? 8 : 0) | (y < -.5f ? 1 : y > .5f ? 2 : 0);
        report();
        return true;
    }
}

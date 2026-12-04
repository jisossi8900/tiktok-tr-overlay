
layService.java
package com.lythar.suboverlay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import org.json.JSONObject;

public class SubtitleOverlayService extends Service {
    public static final String ACTION_START = "com.lythar.suboverlay.START";
    public static final String ACTION_STOP = "com.lythar.suboverlay.STOP";
    public static final String ACTION_TRANSLATE = "com.lythar.suboverlay.TRANSLATE";
    public static final String ACTION_UPDATE_SETTINGS = "com.lythar.suboverlay.UPDATE_SETTINGS";
    public static final String EXTRA_TEXT = "extra_text";

    private static final String CHANNEL_ID = "suboverlay_channel";
    private static final int NOTIF_ID = 42;
    private static final String LOCAL_WS_HOST = "127.0.0.1";
    private static final int LOCAL_WS_PORT = 8765;
    private static final int MAX_WS_PAYLOAD = 1024 * 1024;

    private WindowManager windowManager;
    private LinearLayout containerView;
    private TextView subtitleView;
    private TextView closeButton;
    private WindowManager.LayoutParams params;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SecureRandom secureRandom = new SecureRandom();

    private volatile boolean running = true;
    private volatile boolean localFallbackActive = false;
    private Socket socket;
    private Thread fallbackThread;
    private SharedPreferences prefs;
    private int screenWidth;
    private int screenHeight;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(MainActivity.PREFS_NAME, MODE_PRIVATE);
        startAsForeground();
        setupOverlayWindow();
        applyPreferences();

        if (prefs.getBoolean(MainActivity.KEY_FORCE_WS, false)) {
            ensureLocalFallbackRunning();
        } else {
            submitEnglishText("Hello everyone, welcome to the live stream");
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String action = intent.getAction();
            if (ACTION_STOP.equals(action)) {
                stopSelf();
                return START_NOT_STICKY;
            } else if (ACTION_TRANSLATE.equals(action)) {
                String text = intent.getStringExtra(EXTRA_TEXT);
                submitEnglishText(text);
            } else if (ACTION_UPDATE_SETTINGS.equals(action)) {
                applyPreferences();
            }
        }
        return START_STICKY;
    }

    private void startAsForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "TR Altyazı Overlay",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }

        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openApp, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, SubtitleOverlayService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Notification notification = builder
                .setContentTitle("TR Altyazı Overlay Aktif")
                .setContentText("Altyazı penceresini sürükleyebilir veya kapatabilirsiniz")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(openPi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Durdur", stopPi)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notification);
        }
    }

    private void applyPreferences() {
        int fontSize = prefs.getInt(MainActivity.KEY_FONT_SIZE, 16);
        boolean forceWs = prefs.getBoolean(MainActivity.KEY_FORCE_WS, false);

        mainHandler.post(() -> {
            if (subtitleView != null) {
                subtitleView.setTextSize(fontSize);
            }
        });

        if (forceWs) {
            ensureLocalFallbackRunning();
        }
    }

    public void submitEnglishText(String englishText) {
        if (englishText == null || englishText.trim().isEmpty()) {
            return;
        }

        String libreUrl = prefs.getString(MainActivity.KEY_LIBRE_URL, "");
        String email = prefs.getString(MainActivity.KEY_MYMEMORY_EMAIL, "");

        TranslationRouter.translateEnToTr(englishText, libreUrl, email, new TranslationRouter.Callback() {
            @Override
            public void onResult(String translatedText, String sourceUsed) {
                if (!running) return;
                if (!prefs.getBoolean(MainActivity.KEY_FORCE_WS, false)) {
                    stopLocalFallback();
                }
                updateText(translatedText);
            }

            @Override
            public void onAllFailed(String originalText) {
                if (!running) return;
                updateText("Ücretsiz API yanıt vermedi, yerel yedek kontrol ediliyor...");
                ensureLocalFallbackRunning();
            }
        });
    }

    private void setupOverlayWindow() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics dm = new DisplayMetrics();
        if (windowManager != null && windowManager.getDefaultDisplay() != null) {
            windowManager.getDefaultDisplay().getMetrics(dm);
            screenWidth = dm.widthPixels;
            screenHeight = dm.heightPixels;
        } else {
            screenWidth = 1080;
            screenHeight = 1920;
        }

        containerView = new LinearLayout(this);
        containerView.setOrientation(LinearLayout.HORIZONTAL);
        containerView.setGravity(Gravity.CENTER_VERTICAL);
        containerView.setPadding(28, 16, 18, 16);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#D90F0F16"));
        bg.setCornerRadius(24f);
        bg.setStroke(2, Color.parseColor("#44FFFFFF"));
        containerView.setBackground(bg);

        subtitleView = new TextView(this);
        subtitleView.setText("TR Altyazı Hazır");
        subtitleView.setTextColor(Color.WHITE);
        subtitleView.setTextSize(16f);
        subtitleView.setMaxLines(3);
        subtitleView.setMaxWidth((int) (screenWidth * 0.78f));

        closeButton = new TextView(this);
        closeButton.setText("✕");
        closeButton.setTextColor(Color.parseColor("#B0FFFFFF"));
        closeButton.setTextSize(14f);
        closeButton.setPadding(24, 8, 8, 8);
        closeButton.setOnClickListener(v -> stopSelf());

        containerView.addView(subtitleView);
        containerView.addView(closeButton);

        int layoutFlag = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );

        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 60;
        params.y = 300;

        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        containerView.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            private boolean dragging = false;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x;
                        initialY = params.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - initialTouchX;
                        float dy = event.getRawY() - initialTouchY;
                        if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragging = true;
                        }
                        if (dragging) {
                            int maxX = Math.max(0, screenWidth - containerView.getWidth());
                            int maxY = Math.max(0, screenHeight - containerView.getHeight());
                            params.x = Math.max(0, Math.min(maxX, initialX + (int) dx));
                            params.y = Math.max(0, Math.min(maxY, initialY + (int) dy));
                            windowManager.updateViewLayout(containerView, params);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragging) {
                            int vis = (closeButton.getVisibility() == View.VISIBLE)
                                    ? View.GONE : View.VISIBLE;
                            closeButton.setVisibility(vis);
                        }
                        return true;
                }
                return false;
            }
        });

        windowManager.addView(containerView, params);
    }

    private synchronized void ensureLocalFallbackRunning() {
        if (localFallbackActive || !running) {
            return;
        }
        localFallbackActive = true;

        fallbackThread = new Thread(() -> {
            while (running && localFallbackActive) {
                try {
                    socket = new Socket();
                    socket.connect(new InetSocketAddress(LOCAL_WS_HOST, LOCAL_WS_PORT), 2500);
                    InputStream in = socket.getInputStream();
                    OutputStream out = socket.getOutputStream();

                    byte[] nonce = new byte[16];
                    secureRandom.nextBytes(nonce);
                    String key = Base64.encodeToString(nonce, Base64.NO_WRAP);

                    String handshake = "GET / HTTP/1.1\r\n"
                            + "Host: " + LOCAL_WS_HOST + ":" + LOCAL_WS_PORT + "\r\n"
                            + "Upgrade: websocket\r\n"
                            + "Connection: Upgrade\r\n"
                            + "Sec-WebSocket-Key: " + key + "\r\n"
                            + "Sec-WebSocket-Version: 13\r\n\r\n";
                    out.write(handshake.getBytes(StandardCharsets.US_ASCII));
                    out.flush();

                    String headers = readHttpHeaders(in);
                    if (!headers.contains("101")) {
                        throw new Exception("Handshake başarısız");
                    }

                    updateText("Yerel yedek bağlı...");

                    while (running && localFallbackActive) {
                        String msg = readWsMessage(in, out);
                        if (msg == null) break;
                        if (!msg.isEmpty()) {
                            parseSubtitleJson(msg);
                        }
                    }
                } catch (Exception e) {
                    if (running && localFallbackActive) {
                        updateText("Yerel yedek bekleniyor...");
                    }
                } finally {
                    closeSocketQuietly();
                }

                if (running && localFallbackActive) {
                    try {
                        Thread.sleep(2500);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                }
            }
        });
        fallbackThread.start();
    }

    private synchronized void stopLocalFallback() {
        localFallbackActive = false;
        closeSocketQuietly();
    }

    private String readHttpHeaders(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int prev4 = 0;
        while (true) {
            int b = in.read();
            if (b == -1) throw new Exception("Akış kapandı");
            buf.write(b);
            prev4 = ((prev4 << 8) | b) & 0xFFFFFFFF;
            if (prev4 == 0x0D0A0D0A) break;
            if (buf.size() > 16384) throw new Exception("Header çok büyük");
        }
        return buf.toString(StandardCharsets.US_ASCII.name());
    }

    private String readWsMessage(InputStream in, OutputStream out) throws Exception {
        ByteArrayOutputStream messageBuf = null;
        while (true) {
            int b0 = in.read();
            if (b0 == -1) return null;

            boolean fin = (b0 & 0x80) != 0;
            int opcode = b0 & 0x0F;

            int b1 = in.read();
            if (b1 == -1) return null;
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7F;

            if (len == 126) {
                int hi = in.read();
                int lo = in.read();
                if (hi == -1 || lo == -1) return null;
                len = ((hi & 0xFF) << 8) | (lo & 0xFF);
            } else if (len == 127) {
                long val = 0;
                for (int i = 0; i < 8; i++) {
                    int r = in.read();
                    if (r == -1) return null;
                    val = (val << 8) | (r & 0xFF);
                }
                len = val;
            }

            if (len < 0 || len > MAX_WS_PAYLOAD) {
                throw new Exception("Geçersiz frame boyutu");
            }

            byte[] maskKey = null;
            if (masked) {
                maskKey = new byte[4];
                readExact(in, maskKey, 0, 4);
            }

            byte[] payload = new byte[(int) len];
            if (len > 0) {
                readExact(in, payload, 0, (int) len);
            }

            if (masked && maskKey != null) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] = (byte) (payload[i] ^ maskKey[i % 4]);
                }
            }

            if (opcode == 0x8) {
                return null;
            } else if (opcode == 0x9) {
                sendWsPong(out, payload);
                if (messageBuf == null) return "";
                continue;
            } else if (opcode == 0xA) {
                if (messageBuf == null) return "";
                continue;
            } else if (opcode == 0x1 || opcode == 0x0) {
                if (messageBuf == null) {
                    messageBuf = new ByteArrayOutputStream();
                }
                messageBuf.write(payload);
                if (fin) {
                    return new String(messageBuf.toByteArray(), StandardCharsets.UTF_8);
                }
            } else {
                return "";
            }
        }
    }

    private void sendWsPong(OutputStream out, byte[] payload) {
        try {
            int len = Math.min(payload.length, 125);
            byte[] mask = new byte[4];
            secureRandom.nextBytes(mask);

            ByteArrayOutputStream frame = new ByteArrayOutputStream();
            frame.write(0x8A);
            frame.write(0x80 | len);
            frame.write(mask);
            for (int i = 0; i < len; i++) {
                frame.write(payload[i] ^ mask[i % 4]);
            }
            out.write(frame.toByteArray());
            out.flush();
        } catch (Exception ignored) {}
    }

    private void readExact(InputStream in, byte[] dst, int off, int len) throws Exception {
        int total = 0;
        while (total < len) {
            int n = in.read(dst, off + total, len - total);
            if (n == -1) throw new Exception("Eksik frame");
            total += n;
        }
    }

    private void parseSubtitleJson(String raw) {
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONObject obj = new JSONObject(raw);
            String type = obj.optString("type");
            String line = obj.optString("text", "").trim();
            if (line.isEmpty()) return;

            if ("subtitle".equals(type)) {
                updateText(line);
            } else if ("english".equals(type)) {
                submitEnglishText(line);
            }
        } catch (Exception ignored) {}
    }

    private void updateText(String msg) {
        mainHandler.post(() -> {
            if (subtitleView != null) {
                subtitleView.setText(msg);
            }
        });
    }

    private void closeSocketQuietly() {
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {}
        socket = null;
    }

    @Override
    public void onDestroy() {
        running = false;
        stopLocalFallback();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
        if (containerView != null && windowManager != null) {
            windowManager.removeView(containerView);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

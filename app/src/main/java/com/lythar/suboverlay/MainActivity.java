
package com.lythar.suboverlay;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    public static final String PREFS_NAME = "suboverlay_prefs";
    public static final String KEY_LIBRE_URL = "libre_url";
    public static final String KEY_MYMEMORY_EMAIL = "mymemory_email";
    public static final String KEY_FONT_SIZE = "font_size";
    public static final String KEY_FORCE_WS = "force_ws";

    private static final int OVERLAY_REQ_CODE = 1001;
    private static final int NOTIF_REQ_CODE = 1002;

    private EditText inputTestText;
    private EditText inputLibreUrl;
    private EditText inputEmail;
    private SeekBar seekFontSize;
    private TextView labelFontSize;
    private CheckBox checkForceWs;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        buildUi();
        requestNotificationPermissionIfNeeded();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#121218"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 56, 48, 56);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("TR Altyazı Overlay");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22f);
        title.setPadding(0, 0, 0, 24);
        root.addView(title);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);

        Button btnStart = new Button(this);
        btnStart.setText("Başlat");
        btnStart.setOnClickListener(v -> {
            saveSettings();
            checkAndStartOverlay();
        });

        Button btnStop = new Button(this);
        btnStop.setText("Durdur");
        btnStop.setOnClickListener(v -> stopOverlayService());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnRow.addView(btnStart, lp);
        btnRow.addView(btnStop, lp);
        root.addView(btnRow);

        root.addView(makeLabel("Canlı Test (İngilizce Metin)"));
        inputTestText = makeInput("Hello everyone, welcome to the live stream");
        root.addView(inputTestText);

        Button btnSendTest = new Button(this);
        btnSendTest.setText("Çevir ve Overlay'de Göster");
        btnSendTest.setOnClickListener(v -> {
            saveSettings();
            String txt = inputTestText.getText().toString().trim();
            if (!txt.isEmpty()) {
                sendTextToOverlay(txt);
            }
        });
        root.addView(btnSendTest);

        int savedSize = prefs.getInt(KEY_FONT_SIZE, 16);
        labelFontSize = makeLabel("Yazı Boyutu: " + savedSize + "sp");
        root.addView(labelFontSize);

        seekFontSize = new SeekBar(this);
        seekFontSize.setMax(16); // 12..28 sp
        seekFontSize.setProgress(Math.max(0, Math.min(16, savedSize - 12)));
        seekFontSize.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int sp = 12 + progress;
                labelFontSize.setText("Yazı Boyutu: " + sp + "sp");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                saveSettings();
                notifySettingsUpdated();
            }
        });
        root.addView(seekFontSize);

        checkForceWs = new CheckBox(this);
        checkForceWs.setText("Yerel WebSocket'i (127.0.0.1:8765) doğrudan açık tut");
        checkForceWs.setTextColor(Color.LTGRAY);
        checkForceWs.setChecked(prefs.getBoolean(KEY_FORCE_WS, false));
        checkForceWs.setPadding(0, 20, 0, 20);
        root.addView(checkForceWs);

        root.addView(makeLabel("LibreTranslate URL (Opsiyonel)"));
        inputLibreUrl = makeInput("http://192.168.1.50:5000/translate");
        inputLibreUrl.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        inputLibreUrl.setText(prefs.getString(KEY_LIBRE_URL, ""));
        root.addView(inputLibreUrl);

        root.addView(makeLabel("MyMemory E-posta (Kota artırımı için opsiyonel)"));
        inputEmail = makeInput("ornek@mail.com");
        inputEmail.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        inputEmail.setText(prefs.getString(KEY_MYMEMORY_EMAIL, ""));
        root.addView(inputEmail);

        Button btnSave = new Button(this);
        btnSave.setText("Ayarları Kaydet");
        btnSave.setOnClickListener(v -> {
            saveSettings();
            notifySettingsUpdated();
            Toast.makeText(this, "Ayarlar kaydedildi", Toast.LENGTH_SHORT).show();
        });
        root.addView(btnSave);

        setContentView(scroll);
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#B0B0C0"));
        tv.setTextSize(13f);
        tv.setPadding(0, 24, 0, 8);
        return tv;
    }

    private EditText makeInput(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.GRAY);
        et.setTextColor(Color.WHITE);
        et.setBackgroundColor(Color.parseColor("#1E1E28"));
        et.setPadding(24, 20, 24, 20);
        return et;
    }

    private void saveSettings() {
        prefs.edit()
                .putString(KEY_LIBRE_URL, inputLibreUrl.getText().toString().trim())
                .putString(KEY_MYMEMORY_EMAIL, inputEmail.getText().toString().trim())
                .putInt(KEY_FONT_SIZE, 12 + seekFontSize.getProgress())
                .putBoolean(KEY_FORCE_WS, checkForceWs.isChecked())
                .apply();
    }

    private void checkAndStartOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())
            );
            startActivityForResult(intent, OVERLAY_REQ_CODE);
            return;
        }
        startOverlayService(new Intent(this, SubtitleOverlayService.class)
                .setAction(SubtitleOverlayService.ACTION_START));
    }

    private void sendTextToOverlay(String text) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            checkAndStartOverlay();
            return;
        }
        Intent intent = new Intent(this, SubtitleOverlayService.class)
                .setAction(SubtitleOverlayService.ACTION_TRANSLATE)
                .putExtra(SubtitleOverlayService.EXTRA_TEXT, text);
        startOverlayService(intent);
    }

    private void notifySettingsUpdated() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return;
        }
        Intent intent = new Intent(this, SubtitleOverlayService.class)
                .setAction(SubtitleOverlayService.ACTION_UPDATE_SETTINGS);
        startService(intent);
    }

    private void stopOverlayService() {
        stopService(new Intent(this, SubtitleOverlayService.class));
        Toast.makeText(this, "Overlay durduruldu", Toast.LENGTH_SHORT).show();
    }

    private void startOverlayService(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(
                        new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        NOTIF_REQ_CODE
                );
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == OVERLAY_REQ_CODE) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
                startOverlayService(new Intent(this, SubtitleOverlayService.class)
                        .setAction(SubtitleOverlayService.ACTION_START));
            } else {
                Toast.makeText(this, "Üstte gösterme izni verilmedi", Toast.LENGTH_SHORT).show();
            }
        }
    }
}

package com.recorder.fps120;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

public class MainActivity extends Activity {

    private static final int REQ_OVERLAY = 101;
    private static final int REQ_AUDIO = 102;
    private static final int REQ_MEDIA_PROJECTION = 103;

    private MediaProjectionManager projectionManager;
    private ListView videoListView;
    private ArrayList<File> videoFiles = new ArrayList<>();
    private ArrayAdapter<String> listAdapter;
    private ArrayList<String> videoNames = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        projectionManager = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#121212"));
        root.setPadding(40, 60, 40, 40);

        TextView title = new TextView(this);
        title.setText("Запись экрана в 120 фпс");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Нажми кнопку ниже, выдай доступ 1 раз, затем заходи в PUBG (растяг не слетит).");
        hint.setTextColor(Color.LTGRAY);
        hint.setTextSize(13);
        hint.setPadding(0, 20, 0, 30);
        root.addView(hint);

        Button btnStartFloat = new Button(this);
        btnStartFloat.setText("Добавить в фоновый режим иконку записи");
        btnStartFloat.setBackgroundColor(Color.parseColor("#E53935"));
        btnStartFloat.setTextColor(Color.WHITE);
        btnStartFloat.setOnClickListener(v -> checkPermissionsAndStart());
        root.addView(btnStartFloat);

        TextView listHeader = new TextView(this);
        listHeader.setText("Видео (сразу сохраняются в Галерею):");
        listHeader.setTextColor(Color.WHITE);
        listHeader.setTextSize(16);
        listHeader.setPadding(0, 40, 0, 15);
        root.addView(listHeader);

        videoListView = new ListView(this);
        videoListView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        listAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, videoNames);
        videoListView.setAdapter(listAdapter);

        videoListView.setOnItemClickListener((parent, view, position, id) -> {
            if (videoFiles.isEmpty()) return;
            File file = videoFiles.get(position);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.fromFile(file), "video/mp4");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this, "Открой видео через Галерею: " + file.getName(), Toast.LENGTH_LONG).show();
            }
        });

        root.addView(videoListView);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadVideos();
    }

    private void loadVideos() {
        videoFiles.clear();
        videoNames.clear();
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "ScreenRecorder120");
        if (dir.exists() && dir.listFiles() != null) {
            File[] files = dir.listFiles((d, name) -> name.endsWith(".mp4"));
            if (files != null) {
                Arrays.sort(files, Collections.reverseOrder());
                for (File f : files) {
                    videoFiles.add(f);
                    long mb = f.length() / (1024 * 1024);
                    videoNames.add("🎬 " + f.getName() + " (" + mb + " МБ)");
                }
            }
        }
        if (videoNames.isEmpty()) {
            videoNames.add("Пока нет записей");
        }
        listAdapter.notifyDataSetChanged();
    }

    private void checkPermissionsAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(intent, REQ_OVERLAY);
            return;
        }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }

        startActivityForResult(projectionManager.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY) {
            if (Settings.canDrawOverlays(this)) checkPermissionsAndStart();
        } else if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                Intent serviceIntent = new Intent(this, FloatingRecordService.class);
                serviceIntent.putExtra("RESULT_CODE", resultCode);
                serviceIntent.putExtra("DATA", data);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent);
                } else {
                    startService(serviceIntent);
                }
                Toast.makeText(this, "Иконка добавлена! Заходи в игру.", Toast.LENGTH_SHORT).show();
                moveTaskToBack(true);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            checkPermissionsAndStart();
        }
    }
}

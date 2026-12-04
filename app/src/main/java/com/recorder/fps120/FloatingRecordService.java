package com.recorder.fps120;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.*;

public class FloatingRecordService extends Service {
    private WindowManager wm;
    private TextView btn;
    private WindowManager.LayoutParams lp;
    private MediaProjection mp;
    private VirtualDisplay vd;
    private boolean rec = false, muxed = false;
    private MediaCodec vEnc, aEnc;
    private AudioRecord aRec;
    private MediaMuxer mux;
    private int vTrack = -1, aTrack = -1;
    private final Object lock = new Object();
    private Uri uri;
    private ParcelFileDescriptor pfd;

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("rec120", "120FPS", NotificationManager.IMPORTANCE_LOW));
            Notification n = new Notification.Builder(this, "rec120").setContentTitle("120 FPS").setSmallIcon(android.R.drawable.ic_btn_speak_now).build();
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(1, n);
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        btn = new TextView(this);
        btn.setText("REC"); btn.setTextColor(Color.WHITE); btn.setTextSize(12); btn.setGravity(Gravity.CENTER);
        setStyle(false);
        int s = (int) (48 * getResources().getDisplayMetrics().density);
        lp = new WindowManager.LayoutParams(s, s, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START; lp.x = 30; lp.y = 300;
        btn.setOnTouchListener(new View.OnTouchListener() {
            int ix, iy; float tx, ty; boolean clk;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) { ix = lp.x; iy = lp.y; tx = e.getRawX(); ty = e.getRawY(); clk = true; }
                else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    int dx = (int) (e.getRawX() - tx), dy = (int) (e.getRawY() - ty);
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) clk = false;
                    lp.x = ix + dx; lp.y = iy + dy; wm.updateViewLayout(btn, lp);
                } else if (e.getAction() == MotionEvent.ACTION_UP && clk) { if (!rec) startRec(); else stopRec(); }
                return true;
            }
        });
        wm.addView(btn, lp);
    }

    @Override
    public int onStartCommand(Intent i, int f, int id) {
        if (i != null && i.hasExtra("DATA")) {
            if (mp != null) { try { mp.stop(); } catch (Exception ignored) {} }
            mp = ((MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE)).getMediaProjection(i.getIntExtra("RESULT_CODE", -1), i.getParcelableExtra("DATA"));
            if (mp != null) mp.registerCallback(new MediaProjection.Callback() { public void onStop() { if (rec) stopRec(); } }, new Handler(Looper.getMainLooper()));
        }
        return START_STICKY;
    }
    private void startRec() {
        if (mp == null) { Toast.makeText(this, "Перезапусти через приложение", Toast.LENGTH_SHORT).show(); return; }
        try {
            DisplayMetrics m = new DisplayMetrics(); wm.getDefaultDisplay().getRealMetrics(m);
            int w = (m.widthPixels / 16) * 16, h = (m.heightPixels / 16) * 16;
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Video.Media.DISPLAY_NAME, "PUBG_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4");
            cv.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            if (Build.VERSION.SDK_INT >= 29) { cv.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ScreenRecorder120"); cv.put(MediaStore.Video.Media.IS_PENDING, 1); }
            uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv);
            pfd = getContentResolver().openFileDescriptor(uri, "w");
            mux = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            vTrack = -1; aTrack = -1; muxed = false;

            MediaFormat vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
            vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            vf.setInteger(MediaFormat.KEY_BIT_RATE, 20000000); vf.setInteger(MediaFormat.KEY_FRAME_RATE, 120); vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            vEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            vEnc.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            Surface sf = vEnc.createInputSurface(); vEnc.start();

            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48000, 2);
                    af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); af.setInteger(MediaFormat.KEY_BIT_RATE, 192000);
                    aEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
                    aEnc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); aEnc.start();
                    AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(mp).addMatchingUsage(AudioAttributes.USAGE_GAME).excludeUid(android.os.Process.myUid()).build();
                    int buf = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT) * 2;
                    aRec = new AudioRecord.Builder().setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()).setBufferSizeInBytes(buf).setAudioPlaybackCaptureConfig(cfg).build();
                    if (aRec.getState() == AudioRecord.STATE_INITIALIZED) aRec.startRecording(); else throw new Exception();
                } catch (Throwable t) {
                    if (aRec != null) { try { aRec.release(); } catch (Exception ignored) {} aRec = null; }
                    if (aEnc != null) { try { aEnc.release(); } catch (Exception ignored) {} aEnc = null; }
                }
            }
            vd = mp.createVirtualDisplay("Rec120", w, h, m.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, sf, null, null);
            rec = true; setStyle(true);
            new Thread(this::drainV).start();
            if (aRec != null) new Thread(this::drainA).start();
        } catch (Exception e) { Toast.makeText(this, "Ошибка: " + e.getMessage(), Toast.LENGTH_LONG).show(); stopRec(); }
    }

    private void drainV() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (rec) {
            try {
                int idx = vEnc.dequeueOutputBuffer(info, 10000);
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    synchronized (lock) { vTrack = mux.addTrack(vEnc.getOutputFormat()); if (aRec == null || aTrack != -1) { mux.start(); muxed = true; } }
                } else if (idx >= 0) {
                    ByteBuffer b = vEnc.getOutputBuffer(idx);
                    if (b != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized (lock) { if (muxed && info.size > 0) { b.position(info.offset); b.limit(info.offset + info.size); mux.writeSampleData(vTrack, b, info); } }
                    }
                    vEnc.releaseOutputBuffer(idx, false);
                }
            } catch (Exception ignored) {}
        }
    }

    private void drainA() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo(); byte[] pcm = new byte[4096]; long st = System.nanoTime();
        while (rec) {
            try {
                int r = aRec.read(pcm, 0, pcm.length);
                if (r > 0) {
                    int in = aEnc.dequeueInputBuffer(10000);
                    if (in >= 0) { ByteBuffer b = aEnc.getInputBuffer(in); if (b != null) { b.clear(); b.put(pcm, 0, r); aEnc.queueInputBuffer(in, 0, r, (System.nanoTime() - st) / 1000L, 0); } }
                }
                int out = aEnc.dequeueOutputBuffer(info, 0);
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    synchronized (lock) { aTrack = mux.addTrack(aEnc.getOutputFormat()); if (vTrack != -1 && !muxed) { mux.start(); muxed = true; } }
                } else if (out >= 0) {
                    ByteBuffer b = aEnc.getOutputBuffer(out);
                    if (b != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized (lock) { if (muxed && info.size > 0) { b.position(info.offset); b.limit(info.offset + info.size); mux.writeSampleData(aTrack, b, info); } }
                    }
                    aEnc.releaseOutputBuffer(out, false);
                }
            } catch (Exception ignored) {}
        }
    }

    private void stopRec() {
        boolean was = rec; rec = false; setStyle(false);
        try { Thread.sleep(200); } catch (Exception ignored) {}
        try {
            if (vd != null) { vd.release(); vd = null; }
            if (vEnc != null) { vEnc.stop(); vEnc.release(); vEnc = null; }
            if (aRec != null) { aRec.stop(); aRec.release(); aRec = null; }
            if (aEnc != null) { aEnc.stop(); aEnc.release(); aEnc = null; }
            synchronized (lock) { if (mux != null && muxed) { mux.stop(); mux.release(); } mux = null; muxed = false; }
            if (pfd != null) { pfd.close(); pfd = null; }
            if (uri != null) {
                if (was && Build.VERSION.SDK_INT >= 29) { ContentValues cv = new ContentValues(); cv.put(MediaStore.Video.Media.IS_PENDING, 0); getContentResolver().update(uri, cv, null, null); Toast.makeText(this, "Сохранено!", Toast.LENGTH_SHORT).show(); }
                else if (!was) getContentResolver().delete(uri, null, null);
                uri = null;
            }
        } catch (Exception ignored) {}
    }

    private void setStyle(boolean r) {
        GradientDrawable s = new GradientDrawable(); s.setShape(GradientDrawable.OVAL);
        s.setColor(Color.parseColor(r ? "#E53935" : "#CC222222")); s.setStroke(4, Color.parseColor(r ? "#FFFFFF" : "#E53935"));
        btn.setText(r ? "STOP" : "REC"); btn.setBackground(s);
    }

    @Override
    public void onDestroy() { super.onDestroy(); if (rec) stopRec(); if (btn != null) wm.removeView(btn); if (mp != null) mp.stop(); }
    @Override
    public IBinder onBind(Intent i) { return null; }
}

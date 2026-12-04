package com.recorder.fps120;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.*;

public class FloatingRecordService extends Service {

    private WindowManager windowManager;
    private TextView floatingBtn;
    private WindowManager.LayoutParams params;
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private boolean isRecording = false;
    private int screenWidth, screenHeight, screenDensity;
    private MediaCodec videoEncoder, audioEncoder;
    private AudioRecord audioRecord;
    private MediaMuxer mediaMuxer;
    private int videoTrackIndex = -1, audioTrackIndex = -1;
    private boolean muxerStarted = false;
    private final Object muxerLock = new Object();
    private String currentFilePath;

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel("rec120", "120FPS", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
            startForeground(1, new Notification.Builder(this, "rec120")
                    .setContentTitle("Запись экрана в 120 фпс")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now).build());
        }
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        createFloatingButton();
    }

    private void createFloatingButton() {
        floatingBtn = new TextView(this);
        floatingBtn.setText("REC");
        floatingBtn.setTextColor(Color.WHITE);
        floatingBtn.setTextSize(12);
        floatingBtn.setGravity(Gravity.CENTER);
        updateButtonStyle(false);

        int size = (int) (48 * getResources().getDisplayMetrics().density);
        params = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 30;
        params.y = 300;

        floatingBtn.setOnTouchListener(new View.OnTouchListener() {
            int ix, iy;
            float tx, ty;
            boolean click;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    ix = params.x; iy = params.y; tx = e.getRawX(); ty = e.getRawY(); click = true;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    int dx = (int) (e.getRawX() - tx), dy = (int) (e.getRawY() - ty);
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) click = false;
                    params.x = ix + dx; params.y = iy + dy;
                    windowManager.updateViewLayout(floatingBtn, params);
                } else if (e.getAction() == MotionEvent.ACTION_UP && click) {
                    if (!isRecording) startRecording(); else stopRecording();
                }
                return true;
            }
        });
        windowManager.addView(floatingBtn, params);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("DATA") && mediaProjection == null) {
            MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            mediaProjection = mgr.getMediaProjection(intent.getIntExtra("RESULT_CODE", -1), intent.getParcelableExtra("DATA"));
        }
        return START_STICKY;
    }
    private void startRecording() {
        if (mediaProjection == null) return;
        try {
            DisplayMetrics m = new DisplayMetrics();
            windowManager.getDefaultDisplay().getRealMetrics(m);
            screenWidth = (m.widthPixels / 2) * 2;
            screenHeight = (m.heightPixels / 2) * 2;
            screenDensity = m.densityDpi;

            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "ScreenRecorder120");
            if (!dir.exists()) dir.mkdirs();
            currentFilePath = new File(dir, "PUBG_120FPS_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4").getAbsolutePath();

            mediaMuxer = new MediaMuxer(currentFilePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            videoTrackIndex = -1; audioTrackIndex = -1; muxerStarted = false;

            MediaFormat vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, screenWidth, screenHeight);
            vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            vf.setInteger(MediaFormat.KEY_BIT_RATE, 24000000);
            vf.setInteger(MediaFormat.KEY_FRAME_RATE, 120);
            vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

            videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            videoEncoder.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            Surface surface = videoEncoder.createInputSurface();
            videoEncoder.start();

            if (Build.VERSION.SDK_INT >= 29) {
                MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48000, 2);
                af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                af.setInteger(MediaFormat.KEY_BIT_RATE, 192000);
                audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
                audioEncoder.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                audioEncoder.start();

                AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_MEDIA).build();
                AudioFormat fmt = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build();
                int buf = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT) * 2;
                audioRecord = new AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(buf).setAudioPlaybackCaptureConfig(cfg).build();
                audioRecord.startRecording();
            }

            virtualDisplay = mediaProjection.createVirtualDisplay("Rec120", screenWidth, screenHeight, screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null);
            isRecording = true;
            updateButtonStyle(true);
            new Thread(this::drainVideo).start();
            if (audioRecord != null) new Thread(this::drainAudio).start();
        } catch (Exception e) {
            Toast.makeText(this, "Ошибка: " + e.getMessage(), Toast.LENGTH_LONG).show();
            stopRecording();
        }
    }

    private void drainVideo() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (isRecording) {
            int idx = videoEncoder.dequeueOutputBuffer(info, 10000);
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (muxerLock) {
                    videoTrackIndex = mediaMuxer.addTrack(videoEncoder.getOutputFormat());
                    if (audioRecord == null || audioTrackIndex != -1) { mediaMuxer.start(); muxerStarted = true; }
                }
            } else if (idx >= 0) {
                ByteBuffer buf = videoEncoder.getOutputBuffer(idx);
                if (buf != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    synchronized (muxerLock) {
                        if (muxerStarted && info.size > 0) {
                            buf.position(info.offset); buf.limit(info.offset + info.size);
                            mediaMuxer.writeSampleData(videoTrackIndex, buf, info);
                        }
                    }
                }
                videoEncoder.releaseOutputBuffer(idx, false);
            }
        }
    }

    private void drainAudio() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] pcm = new byte[4096];
        long start = System.nanoTime();
        while (isRecording) {
            int r = audioRecord.read(pcm, 0, pcm.length);
            if (r > 0) {
                int inIdx = audioEncoder.dequeueInputBuffer(10000);
                if (inIdx >= 0) {
                    ByteBuffer inBuf = audioEncoder.getInputBuffer(inIdx);
                    if (inBuf != null) { inBuf.clear(); inBuf.put(pcm, 0, r); audioEncoder.queueInputBuffer(inIdx, 0, r, (System.nanoTime() - start) / 1000L, 0); }
                }
            }
            int outIdx = audioEncoder.dequeueOutputBuffer(info, 0);
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (muxerLock) {
                    audioTrackIndex = mediaMuxer.addTrack(audioEncoder.getOutputFormat());
                    if (videoTrackIndex != -1 && !muxerStarted) { mediaMuxer.start(); muxerStarted = true; }
                }
            } else if (outIdx >= 0) {
                ByteBuffer outBuf = audioEncoder.getOutputBuffer(outIdx);
                if (outBuf != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    synchronized (muxerLock) {
                        if (muxerStarted && info.size > 0) {
                            outBuf.position(info.offset); outBuf.limit(info.offset + info.size);
                            mediaMuxer.writeSampleData(audioTrackIndex, outBuf, info);
                        }
                    }
                }
                audioEncoder.releaseOutputBuffer(outIdx, false);
            }
        }
    }

    private void stopRecording() {
        isRecording = false;
        updateButtonStyle(false);
        try { Thread.sleep(150); } catch (Exception ignored) {}
        try {
            if (virtualDisplay != null) { virtualDisplay.release(); virtualDisplay = null; }
            if (videoEncoder != null) { videoEncoder.stop(); videoEncoder.release(); videoEncoder = null; }
            if (audioRecord != null) { audioRecord.stop(); audioRecord.release(); audioRecord = null; }
            if (audioEncoder != null) { audioEncoder.stop(); audioEncoder.release(); audioEncoder = null; }
            synchronized (muxerLock) {
                if (mediaMuxer != null && muxerStarted) { mediaMuxer.stop(); mediaMuxer.release(); }
                mediaMuxer = null; muxerStarted = false;
            }
            if (currentFilePath != null) {
                MediaScannerConnection.scanFile(this, new String[]{currentFilePath}, new String[]{"video/mp4"}, null);
                Toast.makeText(this, "Сохранено в Галерею!", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception ignored) {}
    }

    private void updateButtonStyle(boolean rec) {
        GradientDrawable s = new GradientDrawable();
        s.setShape(GradientDrawable.OVAL);
        s.setColor(Color.parseColor(rec ? "#E53935" : "#CC222222"));
        s.setStroke(4, Color.parseColor(rec ? "#FFFFFF" : "#E53935"));
        floatingBtn.setText(rec ? "STOP" : "REC");
        floatingBtn.setBackground(s);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (isRecording) stopRecording();
        if (floatingBtn != null) windowManager.removeView(floatingBtn);
        if (mediaProjection != null) mediaProjection.stop();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}

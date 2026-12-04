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
            final long startUs = System.nanoTime() / 1000L;
            new Thread(() -> drainV(startUs)).start();
            if (aRec != null) new Thread(() -> drainA(startUs)).start();
        } catch (Exception e) { Toast.makeText(this, "Ошибка: " + e.getMessage(), Toast.LENGTH_LONG).show(); stopRec(); }
    }

    private void drainV(long startUs) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (rec) {
            try {
                int idx = vEnc.dequeueOutputBuffer(info, 10000);
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    synchronized (lock) { vTrack = mux.addTrack(vEnc.getOutputFormat()); if (aRec == null || aTrack != -1) { mux.start(); muxed = true; } }
                } else if (idx >= 0) {
                    ByteBuffer b = vEnc.getOutputBuffer(idx);
                    if (b != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized (lock) {
                            if (muxed && info.size > 0) {
                                b.position(info.offset); b.limit(info.offset + info.size);
                                info.presentationTimeUs = Math.max(0, (System.nanoTime() / 1000L) - startUs);
                                mux.writeSampleData(vTrack, b, info);
                            }
                        }
                    }
                    vEnc.releaseOutputBuffer(idx, false);
                }
            } catch (Exception ignored) {}
        }
    }

    private void drainA(long startUs) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo(); byte[] pcm = new byte[4096];
        while (rec) {
            try {
                int r = aRec.read(pcm, 0, pcm.length);
                if (r > 0) {
                    int in = aEnc.dequeueInputBuffer(10000);
                    if (in >= 0) { ByteBuffer b = aEnc.getInputBuffer(in); if (b != null) { b.clear(); b.put(pcm, 0, r); aEnc.queueInputBuffer(in, 0, r, Math.max(0, (System.nanoTime() / 1000L) - startUs), 0); } }
                }
                int out = aEnc.dequeueOutputBuffer(info, 0);
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    synchronized (lock) { aTrack = mux.addTrack(aEnc.getOutputFormat()); if (vTrack != -1 && !muxed) { mux.start(); muxed = true; } }
                } else if (out >= 0) {
                    ByteBuffer b = aEnc.getOutputBuffer(out);
                    if (b != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized (lock) {
                            if (muxed && info.size > 0) {
                                b.position(info.offset); b.limit(info.offset + info.size);
                                info.presentationTimeUs = Math.max(0, (System.nanoTime() / 1000L) - startUs);
                                mux.writeSampleData(aTrack, b, info);
                            }
                        }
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

package com.screenshare.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import org.json.JSONObject;
import org.webrtc.DataChannel;
import org.webrtc.DefaultVideoDecoderFactory;
import org.webrtc.DefaultVideoEncoderFactory;
import org.webrtc.EglBase;
import org.webrtc.IceCandidate;
import org.webrtc.MediaConstraints;
import org.webrtc.MediaStream;
import org.webrtc.PeerConnection;
import org.webrtc.PeerConnectionFactory;
import org.webrtc.RtpParameters;
import org.webrtc.RtpReceiver;
import org.webrtc.RtpSender;
import org.webrtc.ScreenCapturerAndroid;
import org.webrtc.SdpObserver;
import org.webrtc.SessionDescription;
import org.webrtc.SurfaceTextureHelper;
import org.webrtc.VideoSource;
import org.webrtc.VideoTrack;

import java.util.ArrayList;

public class CaptureService extends Service {
    private PeerConnection pc;
    private ScreenCapturerAndroid capturer;
    private VideoSource source;
    private SurfaceTextureHelper helper;
    private EglBase egl;
    private PeerConnectionFactory factory;
    private PowerManager.WakeLock wakeLock;
    private boolean offerSent = false;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "STOP".equals(intent.getAction())) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        createChannel();
        Notification n = notification("Screen Share", "Preparing whole-screen share...");
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(1, n);
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ScreenShare:Capture");
            wakeLock.acquire(4 * 60 * 60 * 1000L);
        } catch (Exception ignored) {}
        String device = intent.getStringExtra("device");
        String code = intent.getStringExtra("code");
        int hostW = intent.getIntExtra("hostW", 1920);
        int hostH = intent.getIntExtra("hostH", 1080);
        Intent data = intent.getParcelableExtra("data");
        startCapture(device, code, hostW, hostH, data);
        return START_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel("share", "Screen Share", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("Pairing and whole-screen sharing");
            m.createNotificationChannel(ch);
        }
    }

    private Notification notification(String title, String body) {
        Intent stopIntent = new Intent(this, CaptureService.class);
        stopIntent.setAction("STOP");
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent stopPending = PendingIntent.getService(this, 2, stopIntent, flags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "share") : new Notification.Builder(this);
        return b.setContentTitle(title).setContentText(body).setSmallIcon(android.R.drawable.presence_video_online).setOngoing(true).addAction(android.R.drawable.ic_menu_close_clear_cancel, "STOP SHARING", stopPending).build();
    }

    private void updateNotification(String body) {
        NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        m.notify(1, notification("Screen Share", body));
    }

    private void startCapture(String device, String code, int hostW, int hostH, Intent data) {
        PeerConnectionFactory.InitializationOptions init = PeerConnectionFactory.InitializationOptions.builder(this).createInitializationOptions();
        PeerConnectionFactory.initialize(init);
        egl = EglBase.create();
        factory = PeerConnectionFactory.builder().setVideoEncoderFactory(new DefaultVideoEncoderFactory(egl.getEglBaseContext(), true, true)).setVideoDecoderFactory(new DefaultVideoDecoderFactory(egl.getEglBaseContext())).createPeerConnectionFactory();
        capturer = new ScreenCapturerAndroid(data, new MediaProjection.Callback() {
            @Override public void onStop() { stopSelf(); }
        });
        source = factory.createVideoSource(capturer.isScreencast());
        helper = SurfaceTextureHelper.create("ScreenShareCapture", egl.getEglBaseContext());
        capturer.initialize(helper, this, source.getCapturerObserver());
        DisplayMetrics dm = new DisplayMetrics();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
        double scale = Math.min((double) hostW / dm.widthPixels, (double) hostH / dm.heightPixels);
        int capW = Math.max(320, (int) Math.round(dm.widthPixels * scale));
        int capH = Math.max(320, (int) Math.round(dm.heightPixels * scale));
        if (capW % 2 == 1) capW--;
        if (capH % 2 == 1) capH--;
        capturer.startCapture(capW, capH, 30);
        VideoTrack track = factory.createVideoTrack("screen", source);
        PeerConnection.RTCConfiguration config = new PeerConnection.RTCConfiguration(new ArrayList<>());
        config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
        pc = factory.createPeerConnection(config, new PeerConnection.Observer() {
            public void onSignalingChange(PeerConnection.SignalingState s) {}
            public void onIceConnectionChange(PeerConnection.IceConnectionState s) { updateNotification("Connection: " + s + " - tap STOP SHARING to turn off"); }
            public void onIceConnectionReceivingChange(boolean b) {}
            public void onIceGatheringChange(PeerConnection.IceGatheringState s) {
                if (s == PeerConnection.IceGatheringState.COMPLETE && !offerSent) {
                    offerSent = true;
                    postOffer(device, code);
                }
            }
            public void onIceCandidate(IceCandidate c) {}
            public void onIceCandidatesRemoved(IceCandidate[] c) {}
            public void onAddStream(MediaStream s) {}
            public void onRemoveStream(MediaStream s) {}
            public void onDataChannel(DataChannel d) {}
            public void onRenegotiationNeeded() {}
            public void onAddTrack(RtpReceiver r, MediaStream[] s) {}
            public void onConnectionChange(PeerConnection.PeerConnectionState s) {
                updateNotification(s == PeerConnection.PeerConnectionState.CONNECTED ? "LIVE whole screen on PC - STOP SHARING to turn off" : "Connection: " + s);
            }
        });
        RtpSender sender = pc.addTrack(track, new ArrayList<>());
        try {
            RtpParameters p = sender.getParameters();
            if (!p.encodings.isEmpty()) {
                p.encodings.get(0).maxBitrateBps = 12000000;
                p.encodings.get(0).scaleResolutionDownBy = 1.0;
            }
            p.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION;
            sender.setParameters(p);
        } catch (Exception ignored) {}
        MediaConstraints constraints = new MediaConstraints();
        constraints.mandatory.add(new MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"));
        constraints.mandatory.add(new MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"));
        pc.createOffer(new SimpleSdpObserver() {
            @Override public void onCreateSuccess(SessionDescription sdp) { pc.setLocalDescription(new SimpleSdpObserver(), sdp); }
        }, constraints);
    }

    private void postOffer(String device, String code) {
        new Thread(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("device", device);
                body.put("code", code);
                body.put("offer", pc.getLocalDescription().description);
                body.put("phone", "Android whole screen");
                JSONObject r = null;
                for (int attempt = 0; attempt < 5; attempt++) {
                    r = Api.post("/api/offer", body);
                    if (r.optBoolean("ok")) break;
                    updateNotification("Preparing pairing, retry " + (attempt + 1) + "...");
                    Thread.sleep(1500);
                }
                if (r == null || !r.optBoolean("ok")) {
                    updateNotification("Pairing rejected. Re-tap PC, match number, Allow Yes on PC, then start again.");
                    return;
                }
                updateNotification("Paired. Waiting for PC...");
                for (int i = 0; i < 100; i++) {
                    JSONObject s = Api.get("/api/state?device=" + device + "&code=" + code);
                    String answer = s.optString("answer", "");
                    if (!answer.isEmpty() && pc.signalingState() != PeerConnection.SignalingState.STABLE) {
                        pc.setRemoteDescription(new SimpleSdpObserver(), new SessionDescription(SessionDescription.Type.ANSWER, answer));
                        updateNotification("Starting video to PC...");
                        return;
                    }
                    Thread.sleep(1200);
                }
            } catch (Exception e) {
                updateNotification("Share error: " + e.getMessage());
            }
        }).start();
    }

    @Override
    public void onDestroy() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) {}
        try { if (capturer != null) capturer.stopCapture(); } catch (Exception ignored) {}
        try { if (pc != null) pc.close(); } catch (Exception ignored) {}
        try { if (source != null) source.dispose(); } catch (Exception ignored) {}
        try { if (helper != null) helper.dispose(); } catch (Exception ignored) {}
        try { if (factory != null) factory.dispose(); } catch (Exception ignored) {}
        try { if (egl != null) egl.release(); } catch (Exception ignored) {}
        super.onDestroy();
    }

    private static class SimpleSdpObserver implements SdpObserver {
        public void onCreateSuccess(SessionDescription s) {}
        public void onSetSuccess() {}
        public void onCreateFailure(String s) {}
        public void onSetFailure(String s) {}
    }
}

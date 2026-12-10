package com.cinemotion.controller;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

public final class MotionService extends Service implements OmConnection.Listener {
    static final String CONNECT = "com.cinemotion.controller.CONNECT";
    static final String DEVICE = "device";
    static final String DEVICE_NAME = "deviceName";
    private static final String CANCEL = "com.cinemotion.controller.CANCEL";
    private static final String DISCONNECT = "com.cinemotion.controller.DISCONNECT";
    private static final String CHANNEL = "motion_connection";
    private static final int NOTIFICATION_ID = 1;

    private enum Phase { IDLE, COUNTDOWN, WAITING, SENDING, MOVING, STOPPING }

    record State(boolean connecting, boolean ready, boolean busy, boolean teaching,
                 int taughtCount, String connection, String motion) {}

    final class LocalBinder extends Binder {
        MotionService service() { return MotionService.this; }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final OmConnection link = new OmConnection(handler, this);
    private final List<Movement> taught = new ArrayList<>();
    private final Runnable timer = this::tick;

    private Runnable observer;
    private PowerManager.WakeLock wakeLock;
    private boolean foreground;
    private boolean connecting;
    private boolean ready;
    private boolean teaching;
    private boolean closeAfterStop;
    private boolean stopAfterWrite;
    private String deviceName;
    private String connectionStatus = "Disconnected";
    private String motionStatus = "Ready";
    private Phase phase = Phase.IDLE;
    private List<Movement> sequence = List.of();
    private int index;
    private long deadline;
    private long lastTaughtEnd;
    private int teachWait;
    private String waitLabel;

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Gimbal connection", NotificationManager.IMPORTANCE_LOW));
        wakeLock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CineMotion:Movement");
        wakeLock.setReferenceCounted(false);
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @SuppressWarnings("deprecation")
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (CONNECT.equals(action) && !ready && !connecting) {
            BluetoothDevice device = intent.getParcelableExtra(DEVICE);
            if (device == null) {
                closeSession("Choose a Bluetooth gimbal first.");
                return START_NOT_STICKY;
            }
            deviceName = intent.getStringExtra(DEVICE_NAME);
            connecting = true;
            connectionStatus = "Connecting to " + deviceName;
            motionStatus = "Ready";
            try {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
                foreground = true;
                publish();
                link.connect(this, device);
            } catch (RuntimeException error) {
                closeSession("Connection could not start. Open CineMotion and check Nearby Devices access.");
            }
        } else if (CANCEL.equals(action)) {
            cancel();
        } else if (DISCONNECT.equals(action)) {
            disconnect();
        }
        return START_NOT_STICKY;
    }

    State state() {
        return new State(connecting, ready, phase != Phase.IDLE, teaching, taught.size(),
                connectionStatus, motionStatus);
    }

    void observe(Runnable callback) {
        observer = callback;
        callback.run();
    }

    void removeObserver(Runnable callback) {
        if (observer == callback) observer = null;
    }

    @Override public void connected() {
        connecting = false;
        ready = true;
        connectionStatus = "Connected to " + deviceName;
        publish();
    }

    @Override public void connectionFailed(String message) {
        closeSession(message);
    }

    void beginTeaching() {
        if (!ready || phase != Phase.IDLE || teaching) return;
        taught.clear();
        lastTaughtEnd = 0;
        teaching = true;
        motionStatus = "Teaching · Use Move now to record a step";
        publish();
    }

    List<Movement> finishTeaching() {
        if (phase != Phase.IDLE) return List.of();
        List<Movement> result = List.copyOf(taught);
        taught.clear();
        teaching = false;
        motionStatus = result.isEmpty() ? "No moves recorded" : "Taught movement loaded";
        publish();
        return result;
    }

    void moveNow(Movement step) {
        if (!ready || phase != Phase.IDLE) return;
        if (teaching && taught.size() >= Movement.MAX_STEPS) {
            motionStatus = "Teaching limit reached. Finish teaching to use the recorded moves.";
            publish();
            return;
        }
        teachWait = lastTaughtEnd == 0 ? 0 : (int) Math.min(Movement.MAX_WAIT_TICKS,
                Math.round((SystemClock.elapsedRealtime() - lastTaughtEnd) / 100.0));
        play(List.of(step.withWait(0)), 0);
    }

    void startProgram(List<Movement> steps, int countdownSeconds) {
        if (!ready || phase != Phase.IDLE || teaching || steps.isEmpty()) return;
        play(steps, countdownSeconds);
    }

    private void play(List<Movement> steps, int countdownSeconds) {
        sequence = List.copyOf(steps);
        index = 0;
        long maximumMs = countdownSeconds * 1000L + 15000;
        for (Movement step : steps) maximumMs += step.durationMs() + step.waitMs() + 10000;
        wakeLock.acquire(maximumMs);
        if (countdownSeconds > 0) {
            waitFor(Phase.COUNTDOWN, countdownSeconds * 1000L, "Starts in");
        } else {
            nextStep();
        }
    }

    private void nextStep() {
        Movement step = sequence.get(index);
        if (step.waitMs() > 0) {
            waitFor(Phase.WAITING, step.waitMs(), stepLabel() + " · starts in");
        } else {
            sendStep();
        }
    }

    private void sendStep() {
        phase = Phase.SENDING;
        motionStatus = "Sending " + stepLabel();
        publish();
        Movement step = sequence.get(index);
        link.send(OmProtocol.rotation(step), () -> {
            if (stopAfterWrite) sendStop();
            else waitFor(Phase.MOVING, step.durationMs(), stepLabel() + " · moving");
        });
    }

    private String stepLabel() {
        return "Move " + (index + 1) + " of " + sequence.size();
    }

    private void waitFor(Phase nextPhase, long milliseconds, String label) {
        phase = nextPhase;
        deadline = SystemClock.elapsedRealtime() + milliseconds;
        waitLabel = label;
        tick();
    }

    private void tick() {
        long remaining = deadline - SystemClock.elapsedRealtime();
        if (remaining > 0) {
            motionStatus = waitLabel + " " + ((remaining + 999) / 1000) + " s";
            publish();
            handler.postDelayed(timer, (remaining - 1) % 1000 + 1);
        } else if (phase == Phase.MOVING) {
            if (sequence.get(index).mode() == Movement.Mode.SPEED) {
                phase = Phase.STOPPING;
                link.send(OmProtocol.stop(), () -> {
                    if (stopAfterWrite) finishRun("Movement canceled");
                    else completeStep();
                });
            } else {
                completeStep();
            }
        } else if (phase == Phase.COUNTDOWN) {
            nextStep();
        } else if (phase == Phase.WAITING) {
            sendStep();
        }
    }

    private void completeStep() {
        if (teaching) {
            taught.add(sequence.get(index).withWait(teachWait));
            lastTaughtEnd = SystemClock.elapsedRealtime();
        }
        index++;
        if (index < sequence.size()) nextStep();
        else finishRun(teaching ? "Teaching · " + taught.size() + " recorded" : "Movement complete");
    }

    void cancel() {
        handler.removeCallbacks(timer);
        switch (phase) {
            case COUNTDOWN, WAITING -> finishRun("Movement canceled");
            case SENDING -> {
                stopAfterWrite = true;
                motionStatus = "Canceling movement…";
                publish();
            }
            case MOVING -> sendStop();
            case STOPPING -> stopAfterWrite = true;
            case IDLE -> { }
        }
    }

    private void sendStop() {
        phase = Phase.STOPPING;
        motionStatus = "Stopping movement…";
        publish();
        link.send(OmProtocol.stop(), () -> finishRun("Movement canceled"));
    }

    void disconnect() {
        closeAfterStop = true;
        if (phase == Phase.IDLE) closeSession("Disconnected");
        else cancel();
    }

    private void clearRun() {
        handler.removeCallbacks(timer);
        phase = Phase.IDLE;
        stopAfterWrite = false;
        sequence = List.of();
        if (wakeLock.isHeld()) wakeLock.release();
    }

    private void finishRun(String message) {
        clearRun();
        if (closeAfterStop) closeSession("Disconnected");
        else {
            motionStatus = message;
            publish();
        }
    }

    private void closeSession(String message) {
        clearRun();
        link.close();
        connecting = false;
        ready = false;
        teaching = false;
        closeAfterStop = false;
        connectionStatus = message;
        motionStatus = taught.isEmpty() ? "Ready" : "Recorded moves available";
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foreground = false;
        }
        publish();
        stopSelf();
    }

    private void publish() {
        if (foreground) getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification());
        if (observer != null) observer.run();
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 1,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
        boolean busy = phase != Phase.IDLE;
        PendingIntent action = PendingIntent.getService(this, busy ? 2 : 3,
                new Intent(this, MotionService.class).setAction(busy ? CANCEL : DISCONNECT),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_motion)
                .setContentTitle(connectionStatus)
                .setContentText(motionStatus)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, busy ? "Cancel movement" : "Disconnect", action).build())
                .build();
    }

    @Override public void onDestroy() {
        clearRun();
        link.close();
        observer = null;
        super.onDestroy();
    }
}

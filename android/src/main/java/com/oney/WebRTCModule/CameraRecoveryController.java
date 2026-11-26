package com.oney.WebRTCModule;

import android.content.Context;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Gets the camera back after Android disconnected it while the app still requests capture,
 * usually because another app opened a camera. libwebrtc stops capturing in that case and never
 * opens the camera again by itself. We reopen it on the same capturer, so the same track
 * continues.
 *
 * <h2>Normal path</h2>
 *
 * <p>Each "Later" starts on its own; this is not one call stack.
 *
 * <pre>{@code
 * The capturer reports the disconnect:
 *   onCameraDisconnected(cameraId)
 *     -> startRecovery()                    [remember which camera to wait for]
 *          -> setCaptureInterrupted(true)   [track: mute]
 *          -> startListening()              [register with CameraManager]
 *
 * Later, Android reports a change:
 *   onAvailabilityChanged(cameraId, true)   [our camera is free]
 *     -> onCameraMayBeFree()
 *   or onCameraAccessPrioritiesChanged()    [API 29+]
 *     -> onCameraMayBeFree()
 *   onCameraMayBeFree()
 *     -> scheduleReopen()                   [recoveryState: REOPEN_SCHEDULED]
 *
 * Later, after REOPEN_DELAY_MS (500 ms):
 *   reopenNow()
 *     -> CameraReopener.reopenCamera()      [same capturer, same track]
 *
 * Later, the capturer reports its first frame:
 *   onFramesArrived()
 *     -> endRecovery()                      [unregister, recoveryState: NOT_RECOVERING]
 *     -> setCaptureInterrupted(false)       [track: unmute]
 * }</pre>
 *
 * <p>No polling: a try starts only after an Android callback. Recovery succeeds when the first
 * frame arrives, not when {@code reopenCamera()} returns.
 *
 * <h2>When a try does not work</h2>
 *
 * <pre>{@code
 * The capturer reports, while REOPENING:
 *   start timeout (a 10 s warning)  -> ignore: the open still runs
 *   any other error, or disconnected again
 *     -> onReopenFailed()           [wait for the next signal]
 *
 * After MAX_REOPEN_ATTEMPTS (5) tries:
 *   failRecovery() -> Listener.onRecoveryFailed()   [track: ended]
 * }</pre>
 *
 * <p>A signal that arrives during a try is kept: if the try fails, the next try is scheduled
 * right away. Errors outside a recovery (a slow first open, a rejected camera switch) are only
 * logged.
 *
 * <h2>The app turns the camera off or on</h2>
 *
 * <p>We never turn the camera on after the app turned it off: {@link #setCaptureRequested}(false)
 * stops the recovery, and {@code reopenNow()} checks the same flag under captureStateLock right
 * before it opens the camera.
 *
 * <p>Old events can't touch a new camera session: every time the app turns the camera on or off,
 * startStopCount goes up, and work queued before that is ignored.
 *
 * <p>A copy of the track doesn't stop us: if some code turns on a copy made with clone() while we
 * wait to get the camera back, the camera was already on, so we keep waiting.
 *
 * <h2>Threads and locks</h2>
 *
 * <p>Recovery state changes only on the main thread. The capturer calls us on its camera thread
 * while holding its own lock, so those calls never take captureStateLock: they read the volatile
 * startStopCount and queue their work. {@code reopenNow()} takes captureStateLock, then enters the
 * capturer. Never take captureStateLock from a capturer callback, or the two threads can deadlock.
 *
 * <h2>Android versions</h2>
 *
 * <p>Access priority changes exist from API 29. Before that, if the other app holds the camera
 * through a different camera id, no signal may come, and capture stays interrupted until the app
 * stops and starts capture.
 */
class CameraRecoveryController {

    /** Opens the camera again. Implemented by CameraCaptureController. */
    interface CameraReopener {
        /** Open the camera again on the same capturer, so the same track continues. */
        void reopenCamera();
    }

    /** Hears what happens to capture during a recovery. Implemented by CameraCaptureController. */
    interface Listener {
        /**
         * Capture was interrupted by the system (true) or works again (false). The track stays
         * live. This is not the user pausing their video.
         */
        void onCaptureInterruptedChanged(boolean interrupted);

        /** We could not get the camera back. End the track, so the app shows the camera as off. */
        void onRecoveryFailed();
    }

    /** How far we are in getting the camera back. Not the camera's state: libwebrtc tracks that. */
    private enum RecoveryState {
        /** The camera may be on or off. Only a disconnect starts a recovery. */
        NOT_RECOVERING,
        /** Recovering: another app took the camera. We wait for Android to say "try again". */
        WAITING_FOR_SIGNAL,
        /** Recovering: Android said "try again". We reopen the camera after {@link #REOPEN_DELAY_MS}. */
        REOPEN_SCHEDULED,
        /** Recovering: we reopened the camera. We wait for the first frame or an error. */
        REOPENING
    }

    /** Gives the other app time to finish closing the camera. */
    static final long REOPEN_DELAY_MS = 500;

    /**
     * Tries per recovery before we give up. Each try needs a signal from Android, so this is not a
     * time limit. A try fails both when the camera is broken and when the other app still holds it,
     * and Android may keep sending signals while it does.
     */
    static final int MAX_REOPEN_ATTEMPTS = 5;

    private final CameraManager cameraManager;
    private final CameraReopener reopener;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable reopenNowRunnable = this::reopenNow;

    // Recovery state: main thread only.
    private RecoveryState recoveryState = RecoveryState.NOT_RECOVERING;
    /** Tries started in this recovery, whatever their outcome. */
    private int reopenAttempts = 0;
    /** We told the listener capture is interrupted, and frames have not come back yet. */
    private boolean captureInterrupted = false;
    /**
     * Android hinted that our camera may be free while a try was running. If that try fails,
     * schedule another one at once instead of waiting for a hint that already came.
     */
    private boolean cameraMayBeFreeDuringReopen = false;
    /** The startStopCount when the current recovery started. A newer count means it is outdated. */
    private int recoveryStartStopCount = 0;
    /** The CameraManager id of the camera we are getting back. */
    @Nullable
    private String recoveryCameraId;
    /** Last known state of each camera id while listening: true = free, false = in use. */
    private final Map<String, Boolean> knownAvailability = new HashMap<>();
    /**
     * This recovery already used its one try for "the first report says our camera is free".
     * Set even when a try was already scheduled and the report only joined it.
     */
    private boolean initialAvailabilityRetryUsed = false;
    private boolean listening = false;

    // Shared between threads: see "Threads and locks" in the class doc.

    /**
     * Makes "does the app still want the camera?" and "open the camera" one step, as seen by the
     * thread that stops capture.
     *
     * <p>Guards {@link #appRequestsCapture} and every write of {@link #startStopCount}, so the two
     * always change together. Taken by:
     * <ul>
     *   <li>{@link #setCaptureRequested}, on the thread that starts or stops capture (the WebRTC
     *       executor);</li>
     *   <li>{@link #reopenNow}, on the main thread, around both the check and
     *       {@code reopener.reopenCamera()};</li>
     *   <li>{@link #isStillCurrent}, on the main thread.</li>
     * </ul>
     *
     * <p>Without it, a stop could land between the check in reopenNow() and the reopen: the app's
     * stopCapture() finds no open camera to close, then we open one, and it stays on after the app
     * turned it off. With it, the stop runs either first (we don't open) or after (its
     * stopCapture() closes what we opened).
     *
     * <p>Lock order: this lock, then the capturer's. The capturer calls us on its camera thread
     * while holding its own lock, so never take this lock from a capturer callback: read the
     * volatile {@link #startStopCount} instead, or the two threads can deadlock.
     */
    private final Object captureStateLock = new Object();

    /**
     * The app wants the camera on: true from its startCapture until its stopCapture. Not proof
     * that the camera runs. Guarded by {@link #captureStateLock}.
     */
    private boolean appRequestsCapture = false;

    /**
     * Goes up by one every time the app starts or stops capture. Written under
     * {@link #captureStateLock}; read without it on the camera thread.
     *
     * <p>Queued work carries the count it was created with; {@link #isStillCurrent} drops it once
     * the count has moved on, so work from a stopped or restarted capture can't touch the new one.
     */
    private volatile int startStopCount = 0;

    private final CameraManager.AvailabilityCallback availabilityCallback =
            new CameraManager.AvailabilityCallback() {
                @Override
                public void onCameraAvailable(@NonNull String cameraId) {
                    onAvailabilityChanged(cameraId, true);
                }

                @Override
                public void onCameraUnavailable(@NonNull String cameraId) {
                    onAvailabilityChanged(cameraId, false);
                }

                // API 29+. No @Override, so this compiles with a compileSdkVersion below 29.
                // Seen on a Samsung Galaxy S21 Ultra (Android 15): the system Camera app uses a
                // private camera id, so our camera never looks busy and no availability change
                // comes when the Camera app closes. This signal is what brings the camera back.
                public void onCameraAccessPrioritiesChanged() {
                    onCameraMayBeFree();
                }
            };

    CameraRecoveryController(Context context, CameraReopener reopener, Listener listener) {
        this.cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        this.reopener = reopener;
        this.listener = listener;
    }

    // ---- Normal path, in order ----

    /**
     * Called by the capturer (camera thread) when Android closed our camera device, usually
     * because another app opened a camera. {@code cameraId} is the CameraManager id of the camera
     * that was disconnected, or null if unknown. On the main thread: starts a recovery, or, if we
     * were reopening, counts a failed try. Next: {@link #startRecovery} or
     * {@link #onReopenFailed}.
     */
    void onCameraDisconnected(@Nullable String cameraId) {
        final int eventStartStopCount = currentStartStopCount();
        mainHandler.post(() -> {
            if (!isStillCurrent(eventStartStopCount)) {
                return;
            }
            switch (recoveryState) {
                case NOT_RECOVERING:
                    startRecovery(eventStartStopCount, cameraId);
                    break;
                case REOPENING:
                    // The other app took the camera again during our try.
                    onReopenFailed();
                    break;
                case WAITING_FOR_SIGNAL:
                case REOPEN_SCHEDULED:
                    // Called again while we already wait: nothing to do.
                    break;
            }
        });
    }

    /** Main thread. Tells the listener capture is interrupted and starts listening to Android. */
    private void startRecovery(int eventStartStopCount, @Nullable String cameraId) {
        recoveryStartStopCount = eventStartStopCount;
        recoveryCameraId = cameraId;
        reopenAttempts = 0;
        cameraMayBeFreeDuringReopen = false;
        initialAvailabilityRetryUsed = false;
        setCaptureInterrupted(true);
        recoveryState = RecoveryState.WAITING_FOR_SIGNAL;
        startListening();
    }

    /** Main thread. Android then reports every camera's current state, and later changes. */
    private void startListening() {
        if (listening) {
            return;
        }
        listening = true;
        knownAvailability.clear();
        cameraManager.registerAvailabilityCallback(availabilityCallback, mainHandler);
    }

    /**
     * Main thread, from the availability callback. Turns "our camera is free" into a signal:
     * a change from in use to free, or the first report (once per recovery).
     * Next: {@link #onCameraMayBeFree}.
     */
    private void onAvailabilityChanged(String cameraId, boolean available) {
        if (!listening) {
            return;
        }
        Boolean wasAvailable = knownAvailability.put(cameraId, available);
        if (!available || !cameraId.equals(recoveryCameraId)) {
            // Only our camera becoming free matters.
            return;
        }
        if (Boolean.FALSE.equals(wasAvailable)) {
            // Our camera changed from in use to free.
            onCameraMayBeFree();
        } else if (wasAvailable == null && !initialAvailabilityRetryUsed) {
            // Android reports how every camera is right after we register. Our camera may already
            // be free (the other app released it before we started listening), so try once.
            // Seen on Samsung: our camera is reported free while the Camera app holds a private
            // camera id, so this try fails and we wait for a priority change.
            initialAvailabilityRetryUsed = true;
            onCameraMayBeFree();
        }
    }

    /**
     * Main thread. Android hinted that our camera may be usable again: it became free, or access
     * priorities changed. This is an input, not a try: while waiting, it schedules one try; while
     * a try runs, it remembers the hint in case that try fails. Next: {@link #scheduleReopen},
     * then {@link #reopenNow}.
     */
    private void onCameraMayBeFree() {
        switch (recoveryState) {
            case WAITING_FOR_SIGNAL:
                scheduleReopen();
                break;
            case REOPENING:
                // The other app may have released the camera after our try started. If the try
                // fails, try again instead of waiting for a signal that already came.
                cameraMayBeFreeDuringReopen = true;
                break;
            case REOPEN_SCHEDULED:
                // The scheduled try starts after this signal, so it already covers it.
            case NOT_RECOVERING:
                break;
        }
    }

    /** Main thread. Runs {@link #reopenNow} after {@link #REOPEN_DELAY_MS}. */
    private void scheduleReopen() {
        recoveryState = RecoveryState.REOPEN_SCHEDULED;
        mainHandler.postDelayed(reopenNowRunnable, REOPEN_DELAY_MS);
    }

    /**
     * Main thread, {@link #REOPEN_DELAY_MS} after a signal. Opens the camera again if the app still
     * requests capture and has not stopped or restarted it since. Next: {@link #onFramesArrived} on success, or
     * {@link #onCameraDisconnected} / {@link #onCameraError} leading to {@link #onReopenFailed}.
     */
    private void reopenNow() {
        if (recoveryState != RecoveryState.REOPEN_SCHEDULED) {
            return;
        }
        // Check and open while holding captureStateLock: a setCaptureRequested(false) from another thread
        // either runs before (we don't open) or after (its stopCapture closes what we opened).
        // Lock order: captureStateLock, then the capturer's. The camera thread never takes ours.
        synchronized (captureStateLock) {
            if (!appRequestsCapture || startStopCount != recoveryStartStopCount) {
                endRecovery();
                return;
            }
            recoveryState = RecoveryState.REOPENING;
            cameraMayBeFreeDuringReopen = false;
            reopenAttempts++;
            reopener.reopenCamera();
        }
    }

    /**
     * Called by the capturer (camera thread) when the first frame arrives from a newly opened
     * camera. On the main thread: ends a recovery and tells the listener capture works again.
     */
    void onFramesArrived() {
        final int eventStartStopCount = currentStartStopCount();
        mainHandler.post(() -> {
            if (!isStillCurrent(eventStartStopCount)) {
                return;
            }
            endRecovery();
            setCaptureInterrupted(false);
        });
    }

    /** Main thread. Stops listening and cancels a scheduled try. */
    private void endRecovery() {
        stopListening();
        mainHandler.removeCallbacks(reopenNowRunnable);
        recoveryState = RecoveryState.NOT_RECOVERING;
        reopenAttempts = 0;
        cameraMayBeFreeDuringReopen = false;
        initialAvailabilityRetryUsed = false;
        recoveryCameraId = null;
    }

    // ---- Failures ----

    /**
     * Called by the capturer when the camera could not be opened, a fatal camera error happened, or
     * the camera is slow to start ({@link CameraErrorDescriptions#CAMERA_START_TIMEOUT}, sent from
     * the main thread). On the main thread, and only while reopening: keeps waiting on the start
     * timeout, and counts a failed try otherwise.
     *
     * <p>In any other recovery state the error changes nothing (the capturer already logged it). In
     * {@code NOT_RECOVERING} it is not about a recovery: a slow first open, or a rejected camera switch.
     * Ending the track there would be final, even though the camera may still start.
     */
    void onCameraError(@Nullable String errorDescription) {
        final int eventStartStopCount = currentStartStopCount();
        mainHandler.post(() -> {
            if (!isStillCurrent(eventStartStopCount) || recoveryState != RecoveryState.REOPENING) {
                return;
            }
            if (CameraErrorDescriptions.isStartTimeout(errorDescription)) {
                // Only a warning: the open continues. Wait for the first frame or a real failure.
                return;
            }
            // Usually the other app still has the camera (on Samsung, while its Camera app runs:
            // "too many other open camera devices"), sometimes the camera is broken.
            onReopenFailed();
        });
    }

    /**
     * Main thread. Our try failed. After {@link #MAX_REOPEN_ATTEMPTS} tries: {@link #failRecovery}.
     * Otherwise waits for the next signal.
     */
    private void onReopenFailed() {
        if (reopenAttempts >= MAX_REOPEN_ATTEMPTS) {
            failRecovery();
            return;
        }
        waitForNextSignal();
    }

    /** Main thread. Waits again, and schedules another try at once if a hint came during this one. */
    private void waitForNextSignal() {
        recoveryState = RecoveryState.WAITING_FOR_SIGNAL;
        if (cameraMayBeFreeDuringReopen) {
            cameraMayBeFreeDuringReopen = false;
            onCameraMayBeFree();
        }
    }

    /** Main thread. Ends the recovery and tells the listener to end the track. */
    private void failRecovery() {
        endRecovery();
        captureInterrupted = false;
        listener.onRecoveryFailed();
    }

    // ---- The app starts and stops capture ----

    /**
     * Called (on any thread) when the app turns the camera on (true) or off (false).
     *
     * <p>A real change, off to on or on to off, raises startStopCount. Work queued before it is
     * then dropped, and a recovery that started before it stops. While the app wants the camera
     * off, we never turn it on by ourselves.
     *
     * <p>The same value twice changes nothing. Example: a track and its copy (made with clone())
     * share this camera. If some code turns on the copy while we're waiting to get the camera
     * back, the camera was already on, so we keep waiting. We used to give up at that point,
     * which left the video frozen.
     */
    void setCaptureRequested(boolean requested) {
        final int newStartStopCount;
        synchronized (captureStateLock) {
            if (appRequestsCapture == requested) {
                return;
            }
            appRequestsCapture = requested;
            startStopCount++;
            newStartStopCount = startStopCount;
        }
        mainHandler.post(() -> {
            // A recovery started at this count or a newer one is not ours to end.
            if (recoveryState != RecoveryState.NOT_RECOVERING && recoveryStartStopCount >= newStartStopCount) {
                return;
            }
            endRecovery();
            // Keep captureInterrupted: if the app starts capture again, the first frame clears it.
        });
    }

    // ---- Small helpers (main thread) ----

    private void stopListening() {
        if (!listening) {
            return;
        }
        listening = false;
        knownAvailability.clear();
        cameraManager.unregisterAvailabilityCallback(availabilityCallback);
    }

    private void setCaptureInterrupted(boolean interrupted) {
        if (captureInterrupted == interrupted) {
            return;
        }
        captureInterrupted = interrupted;
        listener.onCaptureInterruptedChanged(interrupted);
    }

    // ---- Capture session safeguards (see the shared fields at the top) ----

    /** Any thread, without captureStateLock: the camera thread must never wait for it. */
    private int currentStartStopCount() {
        return startStopCount;
    }

    /** Main thread. True if the app still requests capture and did not stop or start it since. */
    private boolean isStillCurrent(int eventStartStopCount) {
        synchronized (captureStateLock) {
            return appRequestsCapture && startStopCount == eventStartStopCount;
        }
    }
}

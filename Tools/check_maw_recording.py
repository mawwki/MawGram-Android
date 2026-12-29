#!/usr/bin/env python3
"""Run the production record-button and transition guards on the JVM with Android test doubles."""
from pathlib import Path
import subprocess
import tempfile


UI = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java/org/telegram/ui"
chat = (UI / "ChatActivity.java").read_text()
view = (UI / "Components/ChatActivityEnterView.java").read_text()


def between(source, start, end):
    return source[source.index(start):source.index(end, source.index(start))]


source = """
class RecordingCheck {
    static class Host {
        boolean inTransitionAnimation, isFullyVisible, paused, preview, isFinished, isInsideContainer;
        Host parentLayout = this;
        boolean animating, swiping;
        boolean isPaused() { return paused; }
        boolean isFinishing() { return false; }
        boolean isInPreviewMode() { return preview; }
        boolean isInBubbleMode() { return false; }
        boolean isTransitionAnimationInProgress() { return animating; }
        boolean isSwipeInProgress() { return swiping; }
        boolean isPreviewOpenAnimationInProgress() { return false; }
""" + between(chat, "private boolean isRecordingScreenReady()", "private void checkRaiseSensors()") + """
    }
    static class Button {
        boolean pressed = true;
        float alpha = 1;
        void setPressed(boolean value) { pressed = value; }
        boolean isShown() { return true; }
        float getAlpha() { return alpha; }
        void dismiss() {}
    }
    static class SystemClock {
        static long uptimeMillis() { return 100; }
    }
    static class AndroidUtilities {
        static int canceled;
        static void cancelRunOnUIThread(Runnable task) { canceled++; }
    }
    static class CameraController {
        static final CameraController camera = new CameraController();
        static CameraController getInstance() { return camera; }
        int canceled;
        void cancelOnInitRunnable(Runnable task) { canceled++; }
    }
    Host parentFragment = new Host();
    Object delegate = this, parentActivity = this;
    Button audioVideoButtonContainer = new Button(), audioVideoSendButton = new Button(),
           recordCircle = new Button(), cameraChooserItemOptions;
    boolean destroyed, isLiveComment, isPaused, recordingAudioVideo, calledRecordRunnable;
    boolean recordAudioVideoRunnableStarted, attached = true;
    Runnable recordAudioVideoRunnable, onFinishInitCameraRunnable;
    boolean isAttachedToWindow() { return attached; }
    boolean isShown() { return true; }
    boolean isSendButtonEnabled() { return true; }
    float startedDraggingX;
""" + between(view, "private long recordDownTime", "private boolean hasActiveRecording()") + """
    void check() {
        Host host = parentFragment;
        assert !canAcceptRecordDown(101);
        host.isFullyVisible = true;
        resetRecordGesture();
        assert !canAcceptRecordDown(99);
        assert !canAcceptRecordDown(100);
        assert canAcceptRecordDown(101);
        assert !canStartHeldRecording();
        recordDownTime = 101;
        assert canStartHeldRecording();
        host.inTransitionAnimation = true;
        assert !canAcceptRecordDown(102) && !canStartHeldRecording();
        recordAudioVideoRunnableStarted = waitingForRecordCamera = calledRecordRunnable = true;
        resetRecordGesture();
        host.inTransitionAnimation = false;
        assert AndroidUtilities.canceled == 1 && CameraController.camera.canceled == 1;
        assert !recordAudioVideoRunnableStarted && !waitingForRecordCamera && !calledRecordRunnable;
        assert !audioVideoButtonContainer.pressed && !audioVideoSendButton.pressed && !recordCircle.pressed;
        assert !canStartHeldRecording();
        recordDownTime = 103;
        host.paused = true;
        assert !canStartHeldRecording();
        host.paused = false;
        host.swiping = true;
        assert !canStartHeldRecording();
        host.swiping = false;
        host.animating = true;
        assert !canStartHeldRecording();
        host.animating = false;
        host.preview = true;
        assert !canStartHeldRecording();
        host.preview = false;
        assert canStartHeldRecording();
        audioVideoButtonContainer.alpha = 0;
        assert !canStartHeldRecording();
        audioVideoButtonContainer.alpha = 1;
        attached = false;
        assert !canStartHeldRecording();
        attached = true;
        recordingAudioVideo = calledRecordRunnable = true;
        assert !canStartHeldRecording();
        resetRecordGesture();
        assert recordingAudioVideo && calledRecordRunnable;
        recordingAudioVideo = false;
        destroyed = true;
        assert !canAcceptRecordDown(104);
    }
    public static void main(String[] args) { new RecordingCheck().check(); }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    (Path(tmp) / "RecordingCheck.java").write_text(source)
    subprocess.run(["javac", "RecordingCheck.java"], cwd=tmp, check=True)
    subprocess.run(["java", "-ea", "RecordingCheck"], cwd=tmp, check=True)
print("Recording lifecycle and touch guards passed")

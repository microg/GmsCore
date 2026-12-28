/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.findmydevice;

import android.app.Activity;
import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.os.PowerManager;
import android.os.ResultReceiver;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;
import java.time.Duration;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, shadows = {
        AlarmRingServiceTest.Ringtones.class, AlarmRingServiceTest.Playback.class,
        AlarmRingServiceTest.NotificationStrings.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class AlarmRingServiceTest {
    private ServiceController<AlarmRingService> controller;
    private AlarmRingService service;
    private Playback playback;
    private PowerManager.WakeLock wakeLock;
    private boolean destroyed;
    private AudioManager audio;

    @Before public void setUp() {
        Ringtones.missing = false;
        Playback.fail = false;
        Playback.silent = false;
        Playback.delayMs = 0;
        controller = Robolectric.buildService(AlarmRingService.class).create();
        service = controller.get();
        audio = (AudioManager) service.getSystemService(Context.AUDIO_SERVICE);
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0);
    }

    @After public void tearDown() {
        if (!destroyed && controller != null) controller.destroy();
    }

    private Intent request(String action, String node, ResultReceiver receiver) {
        Intent intent = new Intent(service, AlarmRingService.class).setAction(action);
        if (node != null) intent.putExtra("wearableNodeId", node);
        if (receiver != null) intent.putExtra("wearableResultReceiver", receiver);
        return intent;
    }

    private int start(String node, ResultReceiver receiver) {
        int result = service.onStartCommand(request("alarm_ring_start", node, receiver), 0, 1);
        Ringtone ringtone = ReflectionHelpers.getField(service, "ringtone");
        if (ringtone != null) playback = Shadow.extract(ringtone);
        wakeLock = ReflectionHelpers.getField(service, "wakeLock");
        return result;
    }

    private void stop(String node) {
        service.onStartCommand(request("alarm_ring_stop", node, null), 0, 2);
    }

    @Test public void startsForegroundBeforeReceivingAnyCommand() {
        Notification notification = shadowOf(service).getLastForegroundNotification();
        assertNotNull(notification);
        assertTrue((notification.flags & Notification.FLAG_ONGOING_EVENT) != 0);
        assertNotNull(notification.actions[0].actionIntent);
    }

    @Test public void acknowledgesOnlyPlayingAndStopsWithoutRestart() {
        Reply reply = new Reply();
        assertEquals(Service.START_NOT_STICKY, start("watch", reply));
        assertEquals(Activity.RESULT_OK, reply.result);
        assertTrue(playback.playing);
        assertTrue(wakeLock.isHeld());
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), audio.getStreamVolume(AudioManager.STREAM_ALARM));
        stop("watch");
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM));
        assertFalse(playback.playing);
        assertFalse(wakeLock.isHeld());
        assertTrue(shadowOf(service).isStoppedBySelf());
    }

    @Test public void repeatedStartsDoNotExtendDeadline() {
        start("watch", null);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(45));
        Reply reply = new Reply();
        start("watch", reply);
        assertEquals(Activity.RESULT_OK, reply.result);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(15));
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM));
        assertFalse(playback.playing);
        assertFalse(wakeLock.isHeld());
        assertTrue(shadowOf(service).isStoppedBySelf());
    }

    @Test public void foreignNodeCannotCancelOrTakeOver() {
        start("first", null);
        stop("second");
        Reply reply = new Reply();
        start("second", reply);
        assertEquals(Activity.RESULT_CANCELED, reply.result);
        assertTrue(playback.playing);
        assertFalse(shadowOf(service).isStoppedBySelf());
        stop("first");
        assertFalse(playback.playing);
    }

    @Test public void wearableCannotCancelCloudRing() {
        start(null, null);
        stop("watch");
        assertTrue(playback.playing);
        stop(null);
        assertFalse(playback.playing);
    }

    @Test public void cloudEntryPointsKeepExplicitStartAndStopActions() {
        AlarmRingService.Companion.startRing(service);
        Intent start = shadowOf(service).getNextStartedService();
        assertEquals("alarm_ring_start", start.getAction());
        assertEquals(AlarmRingService.class.getName(), start.getComponent().getClassName());
        AlarmRingService.Companion.stopRing(service);
        Intent stop = shadowOf(service).getNextStartedService();
        assertEquals("alarm_ring_stop", stop.getAction());
        assertEquals(AlarmRingService.class.getName(), stop.getComponent().getClassName());
    }

    @Test public void notificationStopIsExplicitImmutableAndStopsWearableRing() {
        start("watch", null);
        Notification notification = shadowOf(service).getLastForegroundNotification();
        android.app.PendingIntent stop = notification.actions[0].actionIntent;
        assertTrue((shadowOf(stop).getFlags() & android.app.PendingIntent.FLAG_IMMUTABLE) != 0);
        Intent intent = shadowOf(stop).getSavedIntent();
        assertEquals(AlarmRingService.class.getName(), intent.getComponent().getClassName());
        service.onStartCommand(intent, 0, 2);
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM));
        assertFalse(playback.playing);
        assertTrue(shadowOf(service).isStoppedBySelf());
    }

    @Test public void playbackFailureCancelsAndReleasesResources() {
        Playback.fail = true;
        assertFailedStart();
    }

    @Test public void nonPlayingRingtoneDoesNotAcknowledgeSuccess() {
        Playback.silent = true;
        assertFailedStart();
    }

    @Test public void delayedPlaybackAcknowledgesOnceReadyAndKeepsOriginalRingDeadline() {
        Playback.delayMs = 500;
        Reply reply = new Reply();
        start("watch", reply);
        assertEquals(42, reply.result);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(499));
        assertEquals(42, reply.result);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1));
        assertEquals(Activity.RESULT_OK, reply.result);
        assertEquals(1, reply.calls);
        Reply repeat = new Reply();
        start("watch", repeat);
        assertEquals(Activity.RESULT_OK, repeat.result);
        assertEquals(1, playback.plays);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(59_500));
        assertFalse(playback.playing);
        assertFalse(wakeLock.isHeld());
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM));
        assertTrue(shadowOf(service).isStoppedBySelf());
        assertEquals(1, reply.calls);
    }

    @Test public void neverStartingPlaybackFailsWithinTwoSecondsAndRestoresVolume() {
        Playback.silent = true;
        Reply reply = new Reply();
        start("watch", reply);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1999));
        assertEquals(42, reply.result);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1));
        assertEquals(Activity.RESULT_CANCELED, reply.result);
        assertEquals(1, reply.calls);
        assertFalse(wakeLock.isHeld());
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM));
        assertTrue(shadowOf(service).isStoppedBySelf());
    }

    @Test public void pendingRepeatsDoNotRestartPlaybackExtendReadinessOrAccumulateReceivers() {
        Playback.silent = true;
        Reply first = new Reply();
        start("watch", first);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500));
        for (int i = 0; i < 20; i++) {
            Reply repeat = new Reply();
            start("watch", repeat);
            assertEquals(Activity.RESULT_CANCELED, repeat.result);
            assertEquals(1, repeat.calls);
        }
        assertEquals(1, playback.plays);
        assertEquals(42, first.result);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
        assertEquals(Activity.RESULT_CANCELED, first.result);
        assertEquals(1, first.calls);
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM));
    }

    @Test public void stopBeforeReadyCancelsReceiverAndPreventsLateSuccess() {
        Playback.delayMs = 500;
        Reply reply = new Reply();
        start("watch", reply);
        stop("watch");
        assertEquals(Activity.RESULT_CANCELED, reply.result);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
        assertEquals(Activity.RESULT_CANCELED, reply.result);
        assertEquals(1, reply.calls);
        assertFalse(playback.playing);
        assertFalse(wakeLock.isHeld());
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM));
    }

    @Test public void destroyBeforeReadyCancelsReceiverAndPreventsLateSuccess() {
        Playback.delayMs = 500;
        Reply reply = new Reply();
        start("watch", reply);
        controller.destroy();
        destroyed = true;
        assertEquals(Activity.RESULT_CANCELED, reply.result);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
        assertEquals(Activity.RESULT_CANCELED, reply.result);
        assertEquals(1, reply.calls);
        assertFalse(playback.playing);
        assertFalse(wakeLock.isHeld());
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM));
    }

    @Test public void pendingPlaybackRetainsOwnerAgainstForeignStartAndStop() {
        Playback.delayMs = 500;
        Reply owner = new Reply();
        start("first", owner);
        stop("second");
        Reply foreign = new Reply();
        start("second", foreign);
        assertEquals(Activity.RESULT_CANCELED, foreign.result);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
        assertEquals(Activity.RESULT_OK, owner.result);
        assertTrue(playback.playing);
        assertEquals(1, playback.plays);
    }

    @Test public void missingRingtoneCancelsAndStops() {
        Ringtones.missing = true;
        assertFailedStart();
    }

    private void assertFailedStart() {
        Reply reply = new Reply();
        start("watch", reply);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertEquals(Activity.RESULT_CANCELED, reply.result);
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM));
        assertNull(ReflectionHelpers.getField(service, "ringtone"));
        assertNull(ReflectionHelpers.getField(service, "wakeLock"));
        assertTrue(shadowOf(service).isStoppedBySelf());
        assertNull(shadowOf(service).getLastForegroundNotification());
    }

    @Test public void stopOnlyStartupStopsImmediately() {
        stop("watch");
        assertTrue(shadowOf(service).isStoppedBySelf());
        assertNull(shadowOf(service).getLastForegroundNotification());
    }

    @Test public void nullIntentDoesNotRestartRinging() {
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1));
        assertTrue(shadowOf(service).isStoppedBySelf());
        assertNull(shadowOf(service).getLastForegroundNotification());
    }

    @Test public void nullActionStopsStartupWithoutAcquiringWakeLock() {
        service.onStartCommand(new Intent(), 0, 1);
        assertTrue(shadowOf(service).isStoppedBySelf());
        assertNull(ReflectionHelpers.getField(service, "wakeLock"));
    }

    @Test public void destroyAndRepeatedStopReleaseResourcesIdempotently() {
        start("watch", null);
        controller.destroy();
        destroyed = true;
        assertEquals(1, audio.getStreamVolume(AudioManager.STREAM_ALARM));
        assertFalse(playback.playing);
        assertFalse(wakeLock.isHeld());
        stop("watch");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));
        assertFalse(playback.playing);
        assertFalse(wakeLock.isHeld());
    }

    @Test public void mutedAlarmBecomesAudibleAndReturnsToMute() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 0, 0);
        start("watch", null);
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), audio.getStreamVolume(AudioManager.STREAM_ALARM));
        start("watch", null);
        stop("watch");
        assertEquals(0, audio.getStreamVolume(AudioManager.STREAM_ALARM));
    }

    @Test public void nextCreationRestoresVolumeSavedBeforeProcessDeath() {
        service.getSharedPreferences("alarm-ring-volume", Context.MODE_PRIVATE).edit()
                .putInt("original-alarm-volume", 2).commit();
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);
        ServiceController<AlarmRingService> recovered = Robolectric.buildService(AlarmRingService.class).create();
        assertEquals(2, audio.getStreamVolume(AudioManager.STREAM_ALARM));
        assertFalse(service.getSharedPreferences("alarm-ring-volume", Context.MODE_PRIVATE).contains("original-alarm-volume"));
        recovered.destroy();
    }

    private static class Reply extends ResultReceiver {
        int result = 42;
        int calls;
        Reply() { super(null); }
        @Override protected void onReceiveResult(int code, Bundle data) { result = code; calls++; }
    }

    // Core tests run without app resources; only provide notification labels, not service behavior.
    @Implements(android.content.res.Resources.class)
    public static class NotificationStrings extends org.robolectric.shadows.ShadowResources {
        @org.robolectric.annotation.RealObject private android.content.res.Resources resources;
        @Implementation public CharSequence getText(int id) {
            if (id == com.google.android.gms.R.string.wearable_ring_channel) return "Find my phone";
            if (id == com.google.android.gms.R.string.wearable_ring_title) return "Finding your phone";
            if (id == com.google.android.gms.R.string.wearable_ring_message) return "Your phone is ringing.";
            if (id == com.google.android.gms.R.string.wearable_ring_stop) return "Stop";
            return Shadow.directlyOn(resources, android.content.res.Resources.class, "getText",
                    ReflectionHelpers.ClassParameter.from(int.class, id));
        }
    }

    @Implements(RingtoneManager.class)
    public static class Ringtones {
        static boolean missing;
        @Implementation public static Ringtone getRingtone(Context context, Uri uri) {
            return missing ? null : Shadow.newInstanceOf(Ringtone.class);
        }
    }

    @Implements(Ringtone.class)
    public static class Playback {
        static boolean fail;
        static boolean silent;
        static long delayMs;
        boolean playing;
        boolean started;
        long readyAt;
        int plays;
        @Implementation public void setAudioAttributes(android.media.AudioAttributes attributes) { }
        @Implementation public void setLooping(boolean looping) { }
        @Implementation public void play() {
            if (fail) throw new IllegalStateException("Playback unavailable");
            plays++;
            started = true;
            readyAt = android.os.SystemClock.uptimeMillis() + delayMs;
            playing = !silent && delayMs == 0;
        }
        @Implementation public boolean isPlaying() {
            playing = started && !silent && android.os.SystemClock.uptimeMillis() >= readyAt;
            return playing;
        }
        @Implementation public void stop() { started = false; playing = false; }
    }
}

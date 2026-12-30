/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 * Notice: Portions of this file are reproduced from work created and shared by Google and used
 *         according to terms described in the Creative Commons 4.0 Attribution License.
 *         See https://developers.google.com/readme/policies for details.
 */

package com.google.android.gms.cast.framework.media;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

import com.google.android.gms.cast.MediaSeekOptions;
import com.google.android.gms.cast.framework.CastContext;
import com.google.android.gms.cast.framework.CastSession;
import com.google.android.gms.cast.framework.Session;
import com.google.android.gms.cast.framework.SessionManager;

import org.microg.gms.common.PublicApi;

@PublicApi
public class MediaIntentReceiver extends BroadcastReceiver {
    public static final String ACTION_DISCONNECT = "com.google.android.gms.cast.framework.action.DISCONNECT";
    public static final String ACTION_FORWARD = "com.google.android.gms.cast.framework.action.FORWARD";
    public static final String ACTION_REWIND = "com.google.android.gms.cast.framework.action.REWIND";
    public static final String ACTION_SKIP_NEXT = "com.google.android.gms.cast.framework.action.SKIP_NEXT";
    public static final String ACTION_SKIP_PREV = "com.google.android.gms.cast.framework.action.SKIP_PREV";
    public static final String ACTION_STOP_CASTING = "com.google.android.gms.cast.framework.action.STOP_CASTING";
    public static final String ACTION_TOGGLE_PLAYBACK = "com.google.android.gms.cast.framework.action.TOGGLE_PLAYBACK";
    public static final String EXTRA_SKIP_STEP_MS = "googlecast-extra_skip_step_ms";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        SessionManager sessionManager;
        try {
            sessionManager = CastContext.getSharedInstance(context).getSessionManager();
        } catch (Exception e) {
            return;
        }
        Session currentSession = sessionManager.getCurrentSession();
        if (currentSession == null) return;

        switch (intent.getAction()) {
            case ACTION_TOGGLE_PLAYBACK:
                onReceiveActionTogglePlayback(currentSession);
                break;
            case ACTION_SKIP_NEXT:
                onReceiveActionSkipNext(currentSession);
                break;
            case ACTION_SKIP_PREV:
                onReceiveActionSkipPrev(currentSession);
                break;
            case ACTION_FORWARD:
                onReceiveActionForward(currentSession, intent.getLongExtra(EXTRA_SKIP_STEP_MS, 0));
                break;
            case ACTION_REWIND:
                onReceiveActionRewind(currentSession, intent.getLongExtra(EXTRA_SKIP_STEP_MS, 0));
                break;
            case ACTION_STOP_CASTING:
                sessionManager.endCurrentSession(true);
                break;
            case ACTION_DISCONNECT:
                sessionManager.endCurrentSession(false);
                break;
            case Intent.ACTION_MEDIA_BUTTON:
                onReceiveActionMediaButton(currentSession, intent);
                break;
            default:
                onReceiveOtherAction(context, intent.getAction(), intent);
                break;
        }
    }

    protected void onReceiveActionForward(Session currentSession, long forwardStepMs) {
        if (!(currentSession instanceof CastSession)) return;
        RemoteMediaClient client = getRemoteMediaClient((CastSession) currentSession);
        if (client == null || client.isPlayingAd()) return;
        long targetPos = Math.max(0L, client.getApproximateStreamPosition() + forwardStepMs);
        client.seek(new MediaSeekOptions.Builder().setPosition(targetPos).build());
    }

    protected void onReceiveActionMediaButton(Session currentSession, Intent intent) {
        if (!(currentSession instanceof CastSession) || intent == null) return;
        if (intent.hasExtra(Intent.EXTRA_KEY_EVENT)) {
            KeyEvent keyEvent = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
            if (keyEvent != null && keyEvent.getAction() == KeyEvent.ACTION_DOWN) {
                int code = keyEvent.getKeyCode();
                if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                        || code == KeyEvent.KEYCODE_MEDIA_PLAY
                        || code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                    togglePlayback((CastSession) currentSession);
                }
            }
        }
    }

    protected void onReceiveActionRewind(Session currentSession, long rewindStepMs) {
        if (!(currentSession instanceof CastSession)) return;
        RemoteMediaClient client = getRemoteMediaClient((CastSession) currentSession);
        if (client == null || client.isPlayingAd()) return;
        long targetPos = Math.max(0L, client.getApproximateStreamPosition() - rewindStepMs);
        client.seek(new MediaSeekOptions.Builder().setPosition(targetPos).build());
    }

    protected void onReceiveActionSkipNext(Session currentSession) {
        if (!(currentSession instanceof CastSession)) return;
        RemoteMediaClient client = getRemoteMediaClient((CastSession) currentSession);
        if (client != null && !client.isPlayingAd()) {
            client.queueNext(null);
        }
    }

    protected void onReceiveActionSkipPrev(Session currentSession) {
        if (!(currentSession instanceof CastSession)) return;
        RemoteMediaClient client = getRemoteMediaClient((CastSession) currentSession);
        if (client != null && !client.isPlayingAd()) {
            client.queuePrev(null);
        }
    }

    protected void onReceiveActionTogglePlayback(Session currentSession) {
        if (!(currentSession instanceof CastSession)) return;
        togglePlayback((CastSession) currentSession);
    }

    @Deprecated
    protected void onReceiveOtherAction(String action, Intent intent) {
        onReceiveOtherAction(null, action, intent);
    }

    protected void onReceiveOtherAction(Context context, String action, Intent intent) {
    }

    private static void togglePlayback(CastSession castSession) {
        RemoteMediaClient client = getRemoteMediaClient(castSession);
        if (client != null) {
            client.togglePlayback();
        }
    }

    private static RemoteMediaClient getRemoteMediaClient(CastSession castSession) {
        if (castSession == null || !castSession.isConnected()) return null;
        return castSession.getRemoteMediaClient();
    }
}

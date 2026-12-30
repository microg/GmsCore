/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import android.util.Log;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.ApplicationStatus;
import com.google.android.gms.cast.CastDeviceStatus;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.JoinOptions;
import com.google.android.gms.cast.LaunchOptions;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

public class RokuDialReceiverBackend implements CastReceiverBackend {
    private static final String TAG = "GmsCastRokuDialBackend";
    private static final int HTTP_TIMEOUT_MS = 4000;

    private final CastDeviceRegistry.DiscoveredDevice target;
    private final String senderPackageName;
    private final Callback callback;
    private final ExecutorService ioExecutor;
    private final AtomicInteger mediaSessionCounter = new AtomicInteger(1);

    private volatile boolean connected;
    private volatile CastAppIdMapper.AppMapping activeApp;
    private volatile String activeSessionId;
    private volatile String dialInstanceUrl;

    // Live virtual media player state for Cast media namespace <-> Roku ECP / DIAL bridge
    private volatile int activeMediaSessionId = 0;
    private volatile String playerState = "IDLE";
    private volatile String idleReason = null;
    private volatile JSONObject currentMediaObject = null;
    private volatile double currentTimeSec = 0.0;
    private volatile long stateUpdatedAtMs = System.currentTimeMillis();
    private volatile double playbackRate = 1.0;
    private volatile double volumeLevel = 1.0;
    private volatile boolean muted = false;

    public RokuDialReceiverBackend(
            CastDeviceRegistry.DiscoveredDevice target,
            String senderPackageName,
            Callback callback) {
        this.target = target;
        this.senderPackageName = senderPackageName != null ? senderPackageName : "com.google.android.gms";
        this.callback = callback;
        this.ioExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "CastRokuDialIo-" + target.deviceId);
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public void connect() {
        ioExecutor.execute(() -> {
            if (verifyReachable()) {
                connected = true;
                callback.onConnected(CastStatusCodes.SUCCESS);
                emitDeviceStatus();
            } else {
                connected = false;
                callback.onConnected(CastStatusCodes.NETWORK_ERROR);
            }
        });
    }

    @Override
    public void disconnect() {
        ioExecutor.execute(() -> {
            connected = false;
            ioExecutor.shutdown();
        });
    }

    @Override
    public void launchApplication(String applicationId, LaunchOptions launchOptions) {
        ioExecutor.execute(() -> {
            CastAppIdMapper.AppMapping mapping = CastAppIdMapper.resolve(applicationId);
            boolean ok = launchOnTarget(mapping, null, null);
            if (!ok) {
                callback.onApplicationConnectionFailure(CastStatusCodes.APPLICATION_NOT_FOUND);
                return;
            }
            activeApp = mapping;
            if (activeSessionId == null) {
                activeSessionId = UUID.randomUUID().toString();
            }
            ApplicationMetadata metadata = buildMetadata(mapping);
            callback.onApplicationConnectionSuccess(metadata, mapping.displayName, activeSessionId, true);
            callback.onApplicationStatusChanged(new ApplicationStatus(mapping.displayName));
            emitDeviceStatus();
        });
    }

    @Override
    public void joinApplication(String applicationId, String sessionId, JoinOptions joinOptions) {
        ioExecutor.execute(() -> {
            CastAppIdMapper.AppMapping mapping = CastAppIdMapper.resolve(applicationId);
            boolean alreadyRunning = isAppRunningOnTarget(mapping);
            if (!alreadyRunning) {
                boolean launched = launchOnTarget(mapping, null, null);
                if (!launched) {
                    callback.onApplicationConnectionFailure(CastStatusCodes.APPLICATION_NOT_RUNNING);
                    return;
                }
            }
            activeApp = mapping;
            activeSessionId = (sessionId != null && !sessionId.isEmpty()) ? sessionId : UUID.randomUUID().toString();
            ApplicationMetadata metadata = buildMetadata(mapping);
            callback.onApplicationConnectionSuccess(metadata, mapping.displayName, activeSessionId, !alreadyRunning);
            callback.onApplicationStatusChanged(new ApplicationStatus(mapping.displayName));
            emitDeviceStatus();
        });
    }

    @Override
    public void leaveApplication() {
        ioExecutor.execute(() -> {
            activeApp = null;
            activeSessionId = null;
            callback.onApplicationDisconnected(CastStatusCodes.SUCCESS);
            emitDeviceStatus();
        });
    }

    @Override
    public void stopApplication(String sessionId) {
        ioExecutor.execute(() -> {
            if (target.protocol == CastDeviceRegistry.Protocol.ROKU_ECP && target.ecpBaseUrl != null) {
                sendHttpPost(target.ecpBaseUrl + "/keypress/Home", "", "text/plain");
            } else if (dialInstanceUrl != null && !dialInstanceUrl.isEmpty()) {
                sendHttpDelete(dialInstanceUrl);
                dialInstanceUrl = null;
            } else if (target.dialApplicationUrl != null && activeApp != null) {
                sendHttpDelete(target.dialApplicationUrl + "/" + activeApp.dialAppName + "/run");
            }
            playerState = "IDLE";
            idleReason = "CANCELLED";
            activeMediaSessionId = 0;
            activeApp = null;
            activeSessionId = null;
            callback.onApplicationDisconnected(CastStatusCodes.SUCCESS);
            emitDeviceStatus();
        });
    }

    @Override
    public void requestStatus() {
        ioExecutor.execute(() -> {
            syncRemoteMediaState();
            emitDeviceStatus();
        });
    }

    @Override
    public void setVolume(double volume) {
        ioExecutor.execute(() -> {
            double clamped = Math.max(0.0, Math.min(1.0, volume));
            if (target.protocol == CastDeviceRegistry.Protocol.ROKU_ECP && target.ecpBaseUrl != null) {
                if (clamped > volumeLevel + 0.01) {
                    sendHttpPost(target.ecpBaseUrl + "/keypress/VolumeUp", "", "text/plain");
                } else if (clamped < volumeLevel - 0.01) {
                    sendHttpPost(target.ecpBaseUrl + "/keypress/VolumeDown", "", "text/plain");
                }
            }
            volumeLevel = clamped;
            emitDeviceStatus();
        });
    }

    @Override
    public void setMute(boolean mute) {
        ioExecutor.execute(() -> {
            if (this.muted != mute && target.protocol == CastDeviceRegistry.Protocol.ROKU_ECP && target.ecpBaseUrl != null) {
                sendHttpPost(target.ecpBaseUrl + "/keypress/VolumeMute", "", "text/plain");
            }
            this.muted = mute;
            emitDeviceStatus();
        });
    }

    @Override
    public void sendMessage(String namespace, String message, long requestId) {
        ioExecutor.execute(() -> {
            try {
                handleOutgoingNamespaceMessage(namespace, message, requestId);
            } catch (Exception e) {
                Log.w(TAG, "Error bridging namespace message on " + namespace + ": " + e.getMessage());
                callback.onSendMessageFailure(namespace, requestId, CastStatusCodes.FAILED);
            }
        });
    }

    @Override
    public void registerNamespace(String namespace) {
        // Virtual namespaces are handled directly by handleOutgoingNamespaceMessage.
    }

    @Override
    public void unregisterNamespace(String namespace) {
    }

    private void handleOutgoingNamespaceMessage(String namespace, String message, long requestId) throws JSONException {
        if (CastAppIdMapper.NAMESPACE_MEDIA.equals(namespace)) {
            JSONObject payload = new JSONObject(message);
            long clientMsgRequestId = payload.optLong("requestId", requestId);
            String type = payload.optString("type", "").toUpperCase(Locale.ROOT);

            switch (type) {
                case "LOAD":
                case "QUEUE_LOAD":
                    handleMediaLoad(payload);
                    callback.onSendMessageSuccess(namespace, requestId);
                    emitMediaStatus(clientMsgRequestId);
                    break;
                case "PAUSE":
                    if ("PLAYING".equals(playerState) || "BUFFERING".equals(playerState)) {
                        updateProgressClock();
                        playerState = "PAUSED";
                        sendRokuKeypress("Play");
                    }
                    callback.onSendMessageSuccess(namespace, requestId);
                    emitMediaStatus(clientMsgRequestId);
                    break;
                case "PLAY":
                    if (!"PLAYING".equals(playerState)) {
                        stateUpdatedAtMs = System.currentTimeMillis();
                        playerState = "PLAYING";
                        sendRokuKeypress("Play");
                    }
                    callback.onSendMessageSuccess(namespace, requestId);
                    emitMediaStatus(clientMsgRequestId);
                    break;
                case "STOP":
                    updateProgressClock();
                    playerState = "IDLE";
                    idleReason = "CANCELLED";
                    sendRokuKeypress("Back");
                    callback.onSendMessageSuccess(namespace, requestId);
                    emitMediaStatus(clientMsgRequestId);
                    break;
                case "SEEK":
                    double targetTime = payload.optDouble("currentTime", getInterpolatedPositionSec());
                    if (targetTime < getInterpolatedPositionSec()) {
                        sendRokuKeypress("Rev");
                    } else if (targetTime > getInterpolatedPositionSec()) {
                        sendRokuKeypress("Fwd");
                    }
                    currentTimeSec = Math.max(0.0, targetTime);
                    stateUpdatedAtMs = System.currentTimeMillis();
                    callback.onSendMessageSuccess(namespace, requestId);
                    emitMediaStatus(clientMsgRequestId);
                    break;
                case "SET_VOLUME":
                    JSONObject vol = payload.optJSONObject("volume");
                    if (vol != null) {
                        if (vol.has("level")) {
                            volumeLevel = Math.max(0.0, Math.min(1.0, vol.optDouble("level", volumeLevel)));
                        }
                        if (vol.has("muted")) {
                            boolean nextMute = vol.optBoolean("muted", muted);
                            if (nextMute != muted) {
                                sendRokuKeypress("VolumeMute");
                                muted = nextMute;
                            }
                        }
                    }
                    callback.onSendMessageSuccess(namespace, requestId);
                    emitMediaStatus(clientMsgRequestId);
                    emitDeviceStatus();
                    break;
                case "GET_STATUS":
                default:
                    syncRemoteMediaState();
                    callback.onSendMessageSuccess(namespace, requestId);
                    emitMediaStatus(clientMsgRequestId);
                    break;
            }
            return;
        }

        if (CastAppIdMapper.NAMESPACE_MDX.equals(namespace)) {
            handleMdxMessage(namespace, message, requestId);
            return;
        }

        if (CastAppIdMapper.NAMESPACE_HEARTBEAT.equals(namespace)) {
            callback.onSendMessageSuccess(namespace, requestId);
            if (message != null && message.contains("PING")) {
                callback.onTextMessageReceived(namespace, "{\"type\":\"PONG\"}");
            }
            return;
        }

        if (CastAppIdMapper.NAMESPACE_RECEIVER.equals(namespace)) {
            callback.onSendMessageSuccess(namespace, requestId);
            emitDeviceStatus();
            return;
        }

        // Custom app namespace (e.g., Netflix, Spotify, Crunchyroll custom control channel):
        // Forward payload to active DIAL additionalData / run endpoint when available and acknowledge transmission.
        if (target.dialApplicationUrl != null && activeApp != null) {
            sendHttpPost(target.dialApplicationUrl + "/" + activeApp.dialAppName, message, "application/json");
        }
        callback.onSendMessageSuccess(namespace, requestId);
    }

    private void handleMediaLoad(JSONObject payload) throws JSONException {
        JSONObject media = payload.optJSONObject("media");
        if (media == null) {
            JSONArray items = payload.optJSONArray("items");
            if (items != null && items.length() > 0) {
                JSONObject firstItem = items.optJSONObject(0);
                if (firstItem != null) {
                    media = firstItem.optJSONObject("media");
                }
            }
        }

        String contentId = media != null ? media.optString("contentId", "") : "";
        String contentUrl = media != null ? media.optString("contentUrl", contentId) : "";
        String streamUrl = (contentUrl != null && !contentUrl.isEmpty()) ? contentUrl : contentId;
        String contentType = media != null ? media.optString("contentType", "video/mp4") : "video/mp4";
        JSONObject metadata = media != null ? media.optJSONObject("metadata") : null;
        String title = metadata != null ? metadata.optString("title", "Cast Stream") : "Cast Stream";

        CastAppIdMapper.AppMapping mapping = activeApp != null ? activeApp : CastAppIdMapper.resolve("CC1AD845");
        launchMediaOnTarget(mapping, streamUrl, contentType, title);

        currentMediaObject = media != null ? media : new JSONObject().put("contentId", streamUrl).put("contentType", contentType);
        activeMediaSessionId = mediaSessionCounter.getAndIncrement();
        currentTimeSec = Math.max(0.0, payload.optDouble("currentTime", 0.0));
        stateUpdatedAtMs = System.currentTimeMillis();
        boolean autoplay = payload.optBoolean("autoplay", true);
        playerState = autoplay ? "PLAYING" : "PAUSED";
        idleReason = null;
    }

    private void handleMdxMessage(String namespace, String message, long requestId) throws JSONException {
        callback.onSendMessageSuccess(namespace, requestId);
        JSONObject msg = new JSONObject(message);
        String type = msg.optString("type", "");
        if ("getMdxSessionStatus".equalsIgnoreCase(type) || "mdxSessionStatus".equalsIgnoreCase(type)) {
            String screenId = queryDialScreenId();
            JSONObject resp = new JSONObject();
            resp.put("type", "mdxSessionStatus");
            JSONObject data = new JSONObject();
            data.put("screenId", screenId != null ? screenId : target.deviceId);
            data.put("deviceId", target.deviceId);
            resp.put("data", data);
            callback.onTextMessageReceived(namespace, resp.toString());
        } else if (msg.has("v") || msg.has("videoId") || msg.has("contentId")) {
            String videoId = msg.optString("videoId", msg.optString("v", msg.optString("contentId", "")));
            if (!videoId.isEmpty()) {
                CastAppIdMapper.AppMapping yt = CastAppIdMapper.resolve("233637DE");
                launchOnTarget(yt, videoId, "live");
            }
        }
    }

    private String queryDialScreenId() {
        String dialBase = target.dialApplicationUrl;
        if (dialBase == null || dialBase.isEmpty()) {
            return null;
        }
        String appName = activeApp != null ? activeApp.dialAppName : "YouTube";
        HttpResult res = sendHttpGet(dialBase + "/" + appName);
        if (res.code >= 200 && res.code < 300 && res.body != null) {
            try {
                DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
                dbf.setNamespaceAware(false);
                DocumentBuilder db = dbf.newDocumentBuilder();
                Document doc = db.parse(new ByteArrayInputStream(res.body.getBytes(StandardCharsets.UTF_8)));
                NodeList screenIds = doc.getElementsByTagName("screenId");
                if (screenIds != null && screenIds.getLength() > 0) {
                    String sid = screenIds.item(0).getTextContent();
                    if (sid != null && !sid.trim().isEmpty()) {
                        return sid.trim();
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private void emitMediaStatus(long requestId) throws JSONException {
        JSONObject envelope = new JSONObject();
        envelope.put("type", "MEDIA_STATUS");
        envelope.put("requestId", requestId);

        JSONArray statuses = new JSONArray();
        if (activeMediaSessionId > 0 || currentMediaObject != null) {
            JSONObject entry = new JSONObject();
            entry.put("mediaSessionId", activeMediaSessionId > 0 ? activeMediaSessionId : 1);
            entry.put("playbackRate", playbackRate);
            entry.put("playerState", playerState);
            if ("IDLE".equals(playerState) && idleReason != null) {
                entry.put("idleReason", idleReason);
            }
            entry.put("currentTime", getInterpolatedPositionSec());
            // 1 (PAUSE) | 2 (SEEK) | 4 (STREAM_VOLUME) | 8 (STREAM_MUTE) = 15
            entry.put("supportedMediaCommands", 15);
            JSONObject vol = new JSONObject();
            vol.put("level", volumeLevel);
            vol.put("muted", muted);
            entry.put("volume", vol);
            if (currentMediaObject != null) {
                entry.put("media", currentMediaObject);
            }
            statuses.put(entry);
        }
        envelope.put("status", statuses);
        callback.onTextMessageReceived(CastAppIdMapper.NAMESPACE_MEDIA, envelope.toString());
    }

    private void updateProgressClock() {
        currentTimeSec = getInterpolatedPositionSec();
        stateUpdatedAtMs = System.currentTimeMillis();
    }

    private double getInterpolatedPositionSec() {
        if ("PLAYING".equals(playerState)) {
            long elapsedMs = Math.max(0L, System.currentTimeMillis() - stateUpdatedAtMs);
            return currentTimeSec + (elapsedMs / 1000.0) * playbackRate;
        }
        return currentTimeSec;
    }

    private void syncRemoteMediaState() {
        if (target.protocol != CastDeviceRegistry.Protocol.ROKU_ECP || target.ecpBaseUrl == null) {
            return;
        }
        HttpResult res = sendHttpGet(target.ecpBaseUrl + "/query/media-player");
        if (res.code == 200 && res.body != null && res.body.contains("<player")) {
            try {
                DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
                Document doc = dbf.newDocumentBuilder().parse(
                        new ByteArrayInputStream(res.body.getBytes(StandardCharsets.UTF_8)));
                Element root = doc.getDocumentElement();
                String stateAttr = root.getAttribute("state");
                if ("play".equalsIgnoreCase(stateAttr)) {
                    playerState = "PLAYING";
                } else if ("pause".equalsIgnoreCase(stateAttr)) {
                    playerState = "PAUSED";
                } else if ("buffer".equalsIgnoreCase(stateAttr) || "startup".equalsIgnoreCase(stateAttr)) {
                    playerState = "BUFFERING";
                } else if ("close".equalsIgnoreCase(stateAttr) || "stop".equalsIgnoreCase(stateAttr)) {
                    if (activeMediaSessionId > 0) {
                        playerState = "IDLE";
                        idleReason = "FINISHED";
                    }
                }
                NodeList posNodes = root.getElementsByTagName("position");
                if (posNodes != null && posNodes.getLength() > 0) {
                    String posText = posNodes.item(0).getTextContent();
                    if (posText != null) {
                        String digits = posText.replaceAll("[^0-9]", "");
                        if (!digits.isEmpty()) {
                            currentTimeSec = Long.parseLong(digits) / 1000.0;
                            stateUpdatedAtMs = System.currentTimeMillis();
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private boolean verifyReachable() {
        if (target.protocol == CastDeviceRegistry.Protocol.ROKU_ECP && target.ecpBaseUrl != null) {
            HttpResult res = sendHttpGet(target.ecpBaseUrl + "/query/device-info");
            return res.code >= 200 && res.code < 400;
        }
        if (target.locationUrl != null) {
            HttpResult res = sendHttpGet(target.locationUrl);
            return res.code >= 200 && res.code < 400;
        }
        if (target.dialApplicationUrl != null) {
            HttpResult res = sendHttpGet(target.dialApplicationUrl);
            return res.code > 0;
        }
        return false;
    }

    private boolean isAppRunningOnTarget(CastAppIdMapper.AppMapping mapping) {
        if (target.protocol == CastDeviceRegistry.Protocol.ROKU_ECP && target.ecpBaseUrl != null) {
            HttpResult res = sendHttpGet(target.ecpBaseUrl + "/query/active-app");
            if (res.code == 200 && res.body != null) {
                return res.body.contains("id=\"" + mapping.rokuChannelId + "\"")
                        || res.body.toLowerCase(Locale.ROOT).contains(mapping.displayName.toLowerCase(Locale.ROOT));
            }
            return false;
        }
        if (target.dialApplicationUrl != null) {
            HttpResult res = sendHttpGet(target.dialApplicationUrl + "/" + mapping.dialAppName);
            return res.code == 200 && res.body != null && res.body.toLowerCase(Locale.ROOT).contains("<state>running</state>");
        }
        return false;
    }

    private boolean launchOnTarget(CastAppIdMapper.AppMapping mapping, String contentId, String mediaType) {
        if (target.protocol == CastDeviceRegistry.Protocol.ROKU_ECP && target.ecpBaseUrl != null) {
            StringBuilder url = new StringBuilder(target.ecpBaseUrl)
                    .append("/launch/")
                    .append(mapping.rokuChannelId);
            if (contentId != null && !contentId.isEmpty()) {
                url.append("?contentId=").append(urlEncode(contentId));
                if (mediaType != null && !mediaType.isEmpty()) {
                    url.append("&mediaType=").append(urlEncode(mediaType));
                }
            }
            HttpResult res = sendHttpPost(url.toString(), "", "text/plain");
            if (res.code >= 200 && res.code < 300) {
                return true;
            }
            // Fallback if channel not installed and DIAL is also supported on this device
            if (target.dialApplicationUrl == null) {
                return false;
            }
        }

        if (target.dialApplicationUrl != null) {
            String launchPayload = "";
            if (contentId != null && !contentId.isEmpty()) {
                launchPayload = "v=" + urlEncode(contentId);
            }
            HttpResult res = sendHttpPost(
                    target.dialApplicationUrl + "/" + mapping.dialAppName,
                    launchPayload,
                    "text/plain; charset=utf-8"
            );
            if (res.code >= 200 && res.code < 300) {
                if (res.locationHeader != null && !res.locationHeader.isEmpty()) {
                    dialInstanceUrl = res.locationHeader;
                }
                return true;
            }
        }
        return false;
    }

    private void launchMediaOnTarget(CastAppIdMapper.AppMapping mapping, String streamUrl, String contentType, String title) {
        String youtubeVideoId = extractYouTubeVideoId(streamUrl);
        if (youtubeVideoId != null) {
            CastAppIdMapper.AppMapping yt = CastAppIdMapper.resolve("233637DE");
            launchOnTarget(yt, youtubeVideoId, "live");
            return;
        }

        if (target.protocol == CastDeviceRegistry.Protocol.ROKU_ECP && target.ecpBaseUrl != null) {
            String format = inferRokuVideoFormat(streamUrl, contentType);
            boolean isAudio = contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("audio/");
            String rokuMediaFlag = isAudio ? "song" : "movie";
            String channel = mapping.rokuChannelId != null ? mapping.rokuChannelId : "15985";

            StringBuilder url = new StringBuilder(target.ecpBaseUrl)
                    .append("/launch/")
                    .append(channel)
                    .append("?t=").append(isAudio ? "a" : "v")
                    .append("&u=").append(urlEncode(streamUrl))
                    .append("&contentId=").append(urlEncode(streamUrl))
                    .append("&mediaType=").append(rokuMediaFlag)
                    .append("&videoName=").append(urlEncode(title != null ? title : "Cast Video"))
                    .append("&videoFormat=").append(urlEncode(format));
            HttpResult res = sendHttpPost(url.toString(), "", "text/plain");
            if (res.code >= 200 && res.code < 300) {
                return;
            }
            // Fallback to Roku Media Assistant (782875) if PlayOnRoku (15985) returns 404
            if ("15985".equals(channel)) {
                String fallbackUrl = url.toString().replace("/launch/15985?", "/launch/782875?");
                sendHttpPost(fallbackUrl, "", "text/plain");
            }
            return;
        }

        if (target.dialApplicationUrl != null) {
            String body = "url=" + urlEncode(streamUrl) + "&contentType=" + urlEncode(contentType != null ? contentType : "video/mp4");
            HttpResult res = sendHttpPost(
                    target.dialApplicationUrl + "/" + mapping.dialAppName,
                    body,
                    "application/x-www-form-urlencoded"
            );
            if (res.locationHeader != null && !res.locationHeader.isEmpty()) {
                dialInstanceUrl = res.locationHeader;
            }
        }
    }

    private void sendRokuKeypress(String keyName) {
        if (target.protocol == CastDeviceRegistry.Protocol.ROKU_ECP && target.ecpBaseUrl != null) {
            sendHttpPost(target.ecpBaseUrl + "/keypress/" + keyName, "", "text/plain");
        }
    }

    private static String extractYouTubeVideoId(String url) {
        if (url == null || url.isEmpty()) return null;
        if (url.matches("^[A-Za-z0-9_-]{11}$")) {
            return url;
        }
        int vIdx = url.indexOf("v=");
        if (vIdx >= 0 && (url.contains("youtube.com") || url.contains("youtu.be"))) {
            String sub = url.substring(vIdx + 2);
            int amp = sub.indexOf('&');
            return amp > 0 ? sub.substring(0, amp) : sub;
        }
        int shortIdx = url.indexOf("youtu.be/");
        if (shortIdx >= 0) {
            String sub = url.substring(shortIdx + 9);
            int q = sub.indexOf('?');
            return q > 0 ? sub.substring(0, q) : sub;
        }
        return null;
    }

    private static String inferRokuVideoFormat(String streamUrl, String contentType) {
        String ct = contentType != null ? contentType.toLowerCase(Locale.ROOT) : "";
        String u = streamUrl != null ? streamUrl.toLowerCase(Locale.ROOT) : "";
        if (ct.contains("mpegurl") || u.contains(".m3u8")) return "hls";
        if (ct.contains("dash") || u.contains(".mpd")) return "dash";
        if (ct.contains("matroska") || u.contains(".mkv")) return "mkv";
        if (ct.contains("webm") || u.contains(".webm")) return "webm";
        if (ct.contains("mp3") || ct.contains("mpeg") || u.contains(".mp3")) return "mp3";
        return "mp4";
    }

    private ApplicationMetadata buildMetadata(CastAppIdMapper.AppMapping mapping) {
        ApplicationMetadata metadata = new ApplicationMetadata();
        metadata.applicationId = mapping.castAppId;
        metadata.name = mapping.displayName;
        metadata.images = new ArrayList<>();
        metadata.namespaces = new ArrayList<>(mapping.namespaces);
        metadata.senderAppIdentifier = senderPackageName;
        return metadata;
    }

    private void emitDeviceStatus() {
        ApplicationMetadata metadata = activeApp != null ? buildMetadata(activeApp) : null;
        CastDeviceStatus status = new CastDeviceStatus(
                volumeLevel,
                muted,
                activeApp != null ? 1 : 0,
                metadata,
                0,
                null,
                0.05
        );
        callback.onDeviceStatusChanged(status);
    }

    private static String urlEncode(String value) {
        if (value == null) return "";
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return value;
        }
    }

    private static final class HttpResult {
        final int code;
        final String body;
        final String locationHeader;

        HttpResult(int code, String body, String locationHeader) {
            this.code = code;
            this.body = body;
            this.locationHeader = locationHeader;
        }
    }

    private static HttpResult sendHttpGet(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(HTTP_TIMEOUT_MS);
            conn.setReadTimeout(HTTP_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            String body = stream != null ? new String(readBytes(stream), StandardCharsets.UTF_8) : "";
            return new HttpResult(code, body, conn.getHeaderField("Location"));
        } catch (Exception e) {
            return new HttpResult(-1, null, null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static HttpResult sendHttpPost(String urlStr, String payload, String contentType) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(HTTP_TIMEOUT_MS);
            conn.setReadTimeout(HTTP_TIMEOUT_MS);
            conn.setRequestMethod("POST");
            byte[] data = payload != null ? payload.getBytes(StandardCharsets.UTF_8) : new byte[0];
            conn.setRequestProperty("Content-Type", contentType);
            conn.setFixedLengthStreamingMode(data.length);
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                if (data.length > 0) {
                    os.write(data);
                }
            }
            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            String body = stream != null ? new String(readBytes(stream), StandardCharsets.UTF_8) : "";
            String loc = conn.getHeaderField("Location");
            if (loc == null) loc = conn.getHeaderField("LOCATION");
            return new HttpResult(code, body, loc);
        } catch (Exception e) {
            return new HttpResult(-1, null, null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static HttpResult sendHttpDelete(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(HTTP_TIMEOUT_MS);
            conn.setReadTimeout(HTTP_TIMEOUT_MS);
            conn.setRequestMethod("DELETE");
            int code = conn.getResponseCode();
            return new HttpResult(code, "", null);
        } catch (Exception e) {
            return new HttpResult(-1, null, null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static byte[] readBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}

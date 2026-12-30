/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast;

import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;
import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

import java.util.Objects;

@PublicApi
public class MediaInfo extends AutoSafeParcelable {
    public static final int STREAM_TYPE_NONE = 0;
    public static final int STREAM_TYPE_BUFFERED = 1;
    public static final int STREAM_TYPE_LIVE = 2;
    public static final int STREAM_TYPE_INVALID = -1;
    public static final long UNKNOWN_DURATION = -1L;

    @Field(2)
    private String contentId;
    @Field(3)
    private int streamType = STREAM_TYPE_BUFFERED;
    @Field(4)
    private String contentType;
    @Field(5)
    private MediaMetadata metadata;
    @Field(6)
    private long streamDuration = UNKNOWN_DURATION;
    @Field(9)
    private String customDataJson;
    @Field(15)
    private String entity;
    @Field(17)
    private long startAbsoluteTime = -1L;
    @Field(19)
    private String contentUrl;

    private transient JSONObject customData;

    public MediaInfo() {
    }

    public MediaInfo(String contentId) {
        this.contentId = contentId;
    }

    public String getContentId() {
        return contentId != null ? contentId : "";
    }

    public int getStreamType() {
        return streamType;
    }

    public String getContentType() {
        return contentType;
    }

    public MediaMetadata getMetadata() {
        return metadata;
    }

    public long getStreamDuration() {
        return streamDuration;
    }

    public String getContentUrl() {
        return contentUrl;
    }

    public String getEntity() {
        return entity;
    }

    public JSONObject getCustomData() {
        if (customData == null && customDataJson != null && !customDataJson.isEmpty()) {
            try {
                customData = new JSONObject(customDataJson);
            } catch (JSONException ignored) {
            }
        }
        return customData;
    }

    public JSONObject toJson() {
        JSONObject json = new JSONObject();
        try {
            json.put("contentId", getContentId());
            String streamStr = "NONE";
            if (streamType == STREAM_TYPE_BUFFERED) streamStr = "BUFFERED";
            else if (streamType == STREAM_TYPE_LIVE) streamStr = "LIVE";
            json.put("streamType", streamStr);
            if (contentType != null) json.put("contentType", contentType);
            if (contentUrl != null) json.put("contentUrl", contentUrl);
            if (streamDuration >= 0) json.put("duration", streamDuration / 1000.0);
            if (metadata != null) {
                JSONObject metaJson = new JSONObject();
                metaJson.put("metadataType", metadata.getMediaType());
                String title = metadata.getString(MediaMetadata.KEY_TITLE);
                if (title != null) metaJson.put("title", title);
                String subtitle = metadata.getString(MediaMetadata.KEY_SUBTITLE);
                if (subtitle != null) metaJson.put("subtitle", subtitle);
                json.put("metadata", metaJson);
            }
            JSONObject cd = getCustomData();
            if (cd != null) {
                json.put("customData", cd);
            }
        } catch (JSONException ignored) {
        }
        return json;
    }

    public static MediaInfo fromJson(JSONObject json) {
        if (json == null) return null;
        MediaInfo info = new MediaInfo(json.optString("contentId", ""));
        String st = json.optString("streamType", "BUFFERED");
        if ("LIVE".equalsIgnoreCase(st)) info.streamType = STREAM_TYPE_LIVE;
        else if ("NONE".equalsIgnoreCase(st)) info.streamType = STREAM_TYPE_NONE;
        else info.streamType = STREAM_TYPE_BUFFERED;
        info.contentType = json.optString("contentType", null);
        info.contentUrl = json.optString("contentUrl", null);
        if (json.has("duration")) {
            info.streamDuration = (long) (json.optDouble("duration", 0.0) * 1000.0);
        }
        JSONObject metaObj = json.optJSONObject("metadata");
        if (metaObj != null) {
            MediaMetadata meta = new MediaMetadata(metaObj.optInt("metadataType", MediaMetadata.MEDIA_TYPE_GENERIC));
            if (metaObj.has("title")) meta.putString(MediaMetadata.KEY_TITLE, metaObj.optString("title"));
            if (metaObj.has("subtitle")) meta.putString(MediaMetadata.KEY_SUBTITLE, metaObj.optString("subtitle"));
            org.json.JSONArray images = metaObj.optJSONArray("images");
            if (images != null) {
                for (int i = 0; i < images.length(); i++) {
                    JSONObject img = images.optJSONObject(i);
                    if (img != null && img.has("url")) {
                        meta.addImage(new com.google.android.gms.common.images.WebImage(
                                Uri.parse(img.optString("url")),
                                img.optInt("width", 0),
                                img.optInt("height", 0)
                        ));
                    }
                }
            }
            info.metadata = meta;
        }
        JSONObject cd = json.optJSONObject("customData");
        if (cd != null) {
            info.customData = cd;
            info.customDataJson = cd.toString();
        }
        return info;
    }

    public static class Builder {
        private final MediaInfo target;

        public Builder(String contentId) {
            this.target = new MediaInfo(contentId);
        }

        public Builder() {
            this.target = new MediaInfo("");
        }

        public Builder setContentId(String contentId) {
            target.contentId = contentId;
            return this;
        }

        public Builder setStreamType(int streamType) {
            target.streamType = streamType;
            return this;
        }

        public Builder setContentType(String contentType) {
            target.contentType = contentType;
            return this;
        }

        public Builder setMetadata(MediaMetadata metadata) {
            target.metadata = metadata;
            return this;
        }

        public Builder setStreamDuration(long streamDuration) {
            target.streamDuration = streamDuration;
            return this;
        }

        public Builder setContentUrl(String contentUrl) {
            target.contentUrl = contentUrl;
            return this;
        }

        public Builder setEntity(String entity) {
            target.entity = entity;
            return this;
        }

        public Builder setCustomData(JSONObject customData) {
            target.customData = customData;
            target.customDataJson = customData != null ? customData.toString() : null;
            return this;
        }

        public MediaInfo build() {
            return target;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MediaInfo)) return false;
        MediaInfo other = (MediaInfo) o;
        return streamType == other.streamType
                && streamDuration == other.streamDuration
                && Objects.equals(contentId, other.contentId)
                && Objects.equals(contentType, other.contentType)
                && Objects.equals(contentUrl, other.contentUrl)
                && Objects.equals(metadata, other.metadata);
    }

    @Override
    public int hashCode() {
        return Objects.hash(contentId, streamType, contentType, metadata, streamDuration, contentUrl);
    }

    public static final Creator<MediaInfo> CREATOR = new AutoCreator<>(MediaInfo.class);
}

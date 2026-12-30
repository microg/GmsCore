/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast;

import android.os.Bundle;

import com.google.android.gms.common.images.WebImage;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@PublicApi
public class MediaMetadata extends AutoSafeParcelable {
    public static final int MEDIA_TYPE_GENERIC = 0;
    public static final int MEDIA_TYPE_MOVIE = 1;
    public static final int MEDIA_TYPE_TV_SHOW = 2;
    public static final int MEDIA_TYPE_MUSIC_TRACK = 3;
    public static final int MEDIA_TYPE_PHOTO = 4;
    public static final int MEDIA_TYPE_AUDIOBOOK_CHAPTER = 5;
    public static final int MEDIA_TYPE_USER = 100;

    public static final String KEY_CREATION_DATE = "com.google.android.gms.cast.metadata.CREATION_DATE";
    public static final String KEY_RELEASE_DATE = "com.google.android.gms.cast.metadata.RELEASE_DATE";
    public static final String KEY_BROADCAST_DATE = "com.google.android.gms.cast.metadata.BROADCAST_DATE";
    public static final String KEY_TITLE = "com.google.android.gms.cast.metadata.TITLE";
    public static final String KEY_SUBTITLE = "com.google.android.gms.cast.metadata.SUBTITLE";
    public static final String KEY_ARTIST = "com.google.android.gms.cast.metadata.ARTIST";
    public static final String KEY_ALBUM_ARTIST = "com.google.android.gms.cast.metadata.ALBUM_ARTIST";
    public static final String KEY_ALBUM_TITLE = "com.google.android.gms.cast.metadata.ALBUM_TITLE";
    public static final String KEY_BOOK_TITLE = "com.google.android.gms.cast.metadata.BOOK_TITLE";
    public static final String KEY_CHAPTER_NUMBER = "com.google.android.gms.cast.metadata.CHAPTER_NUMBER";
    public static final String KEY_CHAPTER_TITLE = "com.google.android.gms.cast.metadata.CHAPTER_TITLE";
    public static final String KEY_COMPOSER = "com.google.android.gms.cast.metadata.COMPOSER";
    public static final String KEY_DISC_NUMBER = "com.google.android.gms.cast.metadata.DISC_NUMBER";
    public static final String KEY_TRACK_NUMBER = "com.google.android.gms.cast.metadata.TRACK_NUMBER";
    public static final String KEY_SEASON_NUMBER = "com.google.android.gms.cast.metadata.SEASON_NUMBER";
    public static final String KEY_EPISODE_NUMBER = "com.google.android.gms.cast.metadata.EPISODE_NUMBER";
    public static final String KEY_SERIES_TITLE = "com.google.android.gms.cast.metadata.SERIES_TITLE";
    public static final String KEY_STUDIO = "com.google.android.gms.cast.metadata.STUDIO";
    public static final String KEY_WIDTH = "com.google.android.gms.cast.metadata.WIDTH";
    public static final String KEY_HEIGHT = "com.google.android.gms.cast.metadata.HEIGHT";
    public static final String KEY_LOCATION_NAME = "com.google.android.gms.cast.metadata.LOCATION_NAME";
    public static final String KEY_LOCATION_LATITUDE = "com.google.android.gms.cast.metadata.LOCATION_LATITUDE";
    public static final String KEY_LOCATION_LONGITUDE = "com.google.android.gms.cast.metadata.LOCATION_LONGITUDE";
    public static final String KEY_QUEUE_ITEM_ID = "com.google.android.gms.cast.metadata.QUEUE_ITEM_ID";
    public static final String KEY_SECTION_DURATION = "com.google.android.gms.cast.metadata.SECTION_DURATION";
    public static final String KEY_SECTION_START_ABSOLUTE_TIME = "com.google.android.gms.cast.metadata.SECTION_START_ABSOLUTE_TIME";
    public static final String KEY_SECTION_START_TIME_IN_CONTAINER = "com.google.android.gms.cast.metadata.SECTION_START_TIME_IN_CONTAINER";
    public static final String KEY_SECTION_START_TIME_IN_MEDIA = "com.google.android.gms.cast.metadata.SECTION_START_TIME_IN_MEDIA";

    @Field(value = 2, subClass = WebImage.class)
    private List<WebImage> images = new ArrayList<>();
    @Field(3)
    private Bundle fields = new Bundle();
    @Field(4)
    private int mediaType;

    public MediaMetadata() {
        this(MEDIA_TYPE_GENERIC);
    }

    public MediaMetadata(int mediaType) {
        this.mediaType = mediaType;
    }

    public int getMediaType() {
        return mediaType;
    }

    public void clear() {
        fields.clear();
        images.clear();
    }

    public boolean containsKey(String key) {
        return fields != null && fields.containsKey(key);
    }

    public Set<String> keySet() {
        return fields != null ? fields.keySet() : Collections.emptySet();
    }

    public void putString(String key, String value) {
        if (key == null) {
            throw new IllegalArgumentException("null key");
        }
        fields.putString(key, value);
    }

    public String getString(String key) {
        if (key == null) {
            throw new IllegalArgumentException("null key");
        }
        return fields != null ? fields.getString(key) : null;
    }

    public void putInt(String key, int value) {
        if (key == null) {
            throw new IllegalArgumentException("null key");
        }
        fields.putInt(key, value);
    }

    public int getInt(String key) {
        if (key == null) {
            throw new IllegalArgumentException("null key");
        }
        return fields != null ? fields.getInt(key) : 0;
    }

    public void putDouble(String key, double value) {
        if (key == null) {
            throw new IllegalArgumentException("null key");
        }
        fields.putDouble(key, value);
    }

    public double getDouble(String key) {
        if (key == null) {
            throw new IllegalArgumentException("null key");
        }
        return fields != null ? fields.getDouble(key) : 0.0;
    }

    public void putTimeMillis(String key, long value) {
        if (key == null) {
            throw new IllegalArgumentException("null key");
        }
        fields.putLong(key, value);
    }

    public long getTimeMillis(String key) {
        if (key == null) {
            throw new IllegalArgumentException("null key");
        }
        return fields != null ? fields.getLong(key) : 0L;
    }

    public List<WebImage> getImages() {
        return images != null ? images : Collections.emptyList();
    }

    public boolean hasImages() {
        return images != null && !images.isEmpty();
    }

    public void clearImages() {
        if (images != null) {
            images.clear();
        }
    }

    public void addImage(WebImage image) {
        if (images == null) {
            images = new ArrayList<>();
        }
        images.add(image);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof MediaMetadata)) return false;
        MediaMetadata other = (MediaMetadata) obj;
        return mediaType == other.mediaType
                && Objects.equals(images, other.images)
                && bundlesEqual(fields, other.fields);
    }

    private static boolean bundlesEqual(Bundle a, Bundle b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a.size() != b.size()) return false;
        for (String key : a.keySet()) {
            if (!b.containsKey(key)) return false;
            if (!Objects.equals(a.get(key), b.get(key))) return false;
        }
        return true;
    }

    @Override
    public int hashCode() {
        int result = 17;
        if (fields != null) {
            for (String key : fields.keySet()) {
                Object val = fields.get(key);
                result = 31 * result + (val != null ? val.hashCode() : 0);
            }
        }
        result = 31 * result + Objects.hashCode(images);
        return result;
    }

    public static final Creator<MediaMetadata> CREATOR = new AutoCreator<>(MediaMetadata.class);
}
